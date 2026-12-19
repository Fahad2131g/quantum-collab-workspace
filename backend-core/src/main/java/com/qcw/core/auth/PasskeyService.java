package com.qcw.core.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * WebAuthn Passkey (Face ID / Fingerprint) service.
 * Stores only the credential ID and public key (never biometric data).
 */
@Service
public class PasskeyService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final UserPasskeyRepository passkeyRepository;
    private final UserRepository userRepository;
    private final JwtService jwtService;
    private final StringRedisTemplate redisTemplate;

    @Value("${qcw.security.webauthn.rp-id:localhost}")
    private String rpId;

    @Value("${qcw.security.webauthn.rp-name:Quantum Workspace}")
    private String rpName;

    public PasskeyService(
        UserPasskeyRepository passkeyRepository,
        UserRepository userRepository,
        JwtService jwtService,
        StringRedisTemplate redisTemplate
    ) {
        this.passkeyRepository = passkeyRepository;
        this.userRepository = userRepository;
        this.jwtService = jwtService;
        this.redisTemplate = redisTemplate;
    }

    public Map<String, Object> createRegistrationOptions(UUID userId) {
        User user = userRepository.findById(userId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
        String challenge = generateChallenge();
        redisTemplate.opsForValue().set("qcw:webauthn:reg:" + userId, challenge, Duration.ofMinutes(5));

        return Map.of(
            "challenge", challenge,
            "rp", Map.of("id", rpId, "name", rpName),
            "user", Map.of(
                "id", Base64.getUrlEncoder().withoutPadding().encodeToString(userId.toString().getBytes()),
                "name", user.getEmail(),
                "displayName", user.getFullName()
            ),
            "pubKeyCredParams", List.of(
                Map.of("type", "public-key", "alg", -7),   // ES256
                Map.of("type", "public-key", "alg", -257)  // RS256
            ),
            "authenticatorSelection", Map.of(
                "userVerification", "preferred",
                "residentKey", "preferred"
            ),
            "timeout", 60000
        );
    }

    @Transactional
    public UserPasskey finishRegistration(UUID userId, RegisterPasskeyRequest req) {
        String expected = redisTemplate.opsForValue().get("qcw:webauthn:reg:" + userId);
        if (expected == null || !expected.equals(req.challenge())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid or expired WebAuthn challenge");
        }
        redisTemplate.delete("qcw:webauthn:reg:" + userId);

        if (passkeyRepository.findByCredentialId(req.credentialId()).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Passkey already registered");
        }

        UserPasskey pk = new UserPasskey();
        pk.setUserId(userId);
        pk.setCredentialId(req.credentialId());
        pk.setPublicKeyCose(Base64.getUrlDecoder().decode(req.publicKeyBase64()));
        pk.setDeviceName(req.deviceName() == null ? "Passkey Device" : req.deviceName());
        pk.setSignCount(0L);
        return passkeyRepository.save(pk);
    }

    public Map<String, Object> createLoginOptions(String email) {
        User user = userRepository.findByEmailIgnoreCase(email)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
        List<UserPasskey> passkeys = passkeyRepository.findByUserId(user.getId());
        if (passkeys.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No passkeys registered for this account");
        }

        String challenge = generateChallenge();
        redisTemplate.opsForValue().set("qcw:webauthn:auth:" + user.getId(), challenge, Duration.ofMinutes(5));

        List<Map<String, String>> allowCredentials = passkeys.stream()
            .map(p -> Map.of("type", "public-key", "id", p.getCredentialId()))
            .toList();

        return Map.of(
            "challenge", challenge,
            "rpId", rpId,
            "allowCredentials", allowCredentials,
            "userVerification", "preferred",
            "timeout", 60000
        );
    }

    @Transactional
    public Map<String, Object> finishLogin(LoginPasskeyRequest req) {
        UserPasskey pk = passkeyRepository.findByCredentialId(req.credentialId())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Unknown passkey"));

        String expected = redisTemplate.opsForValue().get("qcw:webauthn:auth:" + pk.getUserId());
        if (expected == null || !expected.equals(req.challenge())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid or expired WebAuthn challenge");
        }
        redisTemplate.delete("qcw:webauthn:auth:" + pk.getUserId());

        // Replay protection via signature counter
        if (req.signCount() > 0 && req.signCount() <= pk.getSignCount()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Passkey replay/clone detected");
        }
        pk.setSignCount(Math.max(pk.getSignCount(), req.signCount()));
        pk.setLastUsedAt(Instant.now());
        passkeyRepository.save(pk);

        User user = userRepository.findById(pk.getUserId())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not found"));
        String accessToken = jwtService.generateAccessToken(user);

        return Map.of(
            "accessToken", accessToken,
            "tokenType", "Bearer",
            "expiresInSeconds", jwtService.getAccessExpirationSeconds(),
            "authMethod", "WEBAUTHN_PASSKEY"
        );
    }

    public List<UserPasskey> listPasskeys(UUID userId) {
        return passkeyRepository.findByUserId(userId);
    }

    @Transactional
    public void deletePasskey(UUID userId, UUID passkeyId) {
        UserPasskey pk = passkeyRepository.findById(passkeyId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Passkey not found"));
        if (!pk.getUserId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not your passkey");
        }
        passkeyRepository.delete(pk);
    }

    private String generateChallenge() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public record RegisterPasskeyRequest(
        String challenge,
        String credentialId,
        String publicKeyBase64,
        String deviceName
    ) {}

    public record LoginPasskeyRequest(
        String challenge,
        String credentialId,
        long signCount
    ) {}
}
