package com.qcw.core.auth;

import com.qcw.core.audit.AuditLogService;
import com.qcw.core.rbac.DeviceSessionService;
import com.qcw.core.security.crypto.CryptoService;
import com.yubico.webauthn.AssertionRequest;
import com.yubico.webauthn.AssertionResult;
import com.yubico.webauthn.FinishAssertionOptions;
import com.yubico.webauthn.FinishRegistrationOptions;
import com.yubico.webauthn.RegistrationResult;
import com.yubico.webauthn.RelyingParty;
import com.yubico.webauthn.StartAssertionOptions;
import com.yubico.webauthn.StartRegistrationOptions;
import com.yubico.webauthn.data.AuthenticatorAssertionResponse;
import com.yubico.webauthn.data.AuthenticatorAttestationResponse;
import com.yubico.webauthn.data.AuthenticatorSelectionCriteria;
import com.yubico.webauthn.data.ByteArray;
import com.yubico.webauthn.data.ClientAssertionExtensionOutputs;
import com.yubico.webauthn.data.ClientRegistrationExtensionOutputs;
import com.yubico.webauthn.data.PublicKeyCredential;
import com.yubico.webauthn.data.PublicKeyCredentialCreationOptions;
import com.yubico.webauthn.data.RelyingPartyIdentity;
import com.yubico.webauthn.data.UserIdentity;
import com.yubico.webauthn.data.UserVerificationRequirement;
import com.yubico.webauthn.exception.AssertionFailedException;
import com.yubico.webauthn.exception.RegistrationFailedException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Production-grade WebAuthn / FIDO2 Passkey service using Yubico webauthn-server-core.
 * Performs full cryptographic attestation & ECDSA/RSA signature verification.
 * Biometric data (fingerprint / Face ID) never leaves the user's device.
 */
@Service
public class PasskeyService {

    private final RelyingParty relyingParty;
    private final UserPasskeyRepository passkeyRepository;
    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final JwtService jwtService;
    private final CryptoService cryptoService;
    private final AuditLogService auditLogService;
    private final DeviceSessionService deviceSessionService;
    private final StringRedisTemplate redisTemplate;

    public PasskeyService(
        JpaCredentialRepository credentialRepository,
        UserPasskeyRepository passkeyRepository,
        UserRepository userRepository,
        RefreshTokenRepository refreshTokenRepository,
        JwtService jwtService,
        CryptoService cryptoService,
        AuditLogService auditLogService,
        DeviceSessionService deviceSessionService,
        StringRedisTemplate redisTemplate,
        @Value("${qcw.security.webauthn.rp-id:localhost}") String rpId,
        @Value("${qcw.security.webauthn.rp-name:Quantum Workspace}") String rpName,
        @Value("${qcw.security.webauthn.origin:http://localhost:3000}") String origin
    ) {
        this.passkeyRepository = passkeyRepository;
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.jwtService = jwtService;
        this.cryptoService = cryptoService;
        this.auditLogService = auditLogService;
        this.deviceSessionService = deviceSessionService;
        this.redisTemplate = redisTemplate;

        RelyingPartyIdentity rpIdentity = RelyingPartyIdentity.builder()
            .id(rpId)
            .name(rpName)
            .build();

        this.relyingParty = RelyingParty.builder()
            .identity(rpIdentity)
            .credentialRepository(credentialRepository)
            .origins(Set.of(origin))
            .build();
    }

    /**
     * Step 1 (Register): Returns real WebAuthn PublicKeyCredentialCreationOptions JSON
     * for browser `navigator.credentials.create()`.
     */
    public String startRegistration(UUID userId) {
        User user = userRepository.findById(userId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));

        UserIdentity userIdentity = UserIdentity.builder()
            .name(user.getEmail())
            .displayName(user.getFullName())
            .id(new ByteArray(user.getId().toString().getBytes(StandardCharsets.UTF_8)))
            .build();

        PublicKeyCredentialCreationOptions options = relyingParty.startRegistration(
            StartRegistrationOptions.builder()
                .user(userIdentity)
                .authenticatorSelection(
                    AuthenticatorSelectionCriteria.builder()
                        .userVerification(UserVerificationRequirement.REQUIRED)
                        .build()
                )
                .build()
        );

        try {
            String json = options.toJson();
            redisTemplate.opsForValue().set("qcw:webauthn:reg:" + userId, json, Duration.ofMinutes(5));
            return json;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to serialize WebAuthn options", e);
        }
    }

    /**
     * Step 2 (Register): Cryptographically verifies attestation & saves the device public key.
     */
    @Transactional
    public UserPasskey finishRegistration(UUID userId, String credentialJson, String deviceName) {
        String optionsJson = redisTemplate.opsForValue().get("qcw:webauthn:reg:" + userId);
        if (optionsJson == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Registration challenge expired or missing");
        }
        redisTemplate.delete("qcw:webauthn:reg:" + userId);

        try {
            PublicKeyCredentialCreationOptions request = PublicKeyCredentialCreationOptions.fromJson(optionsJson);
            PublicKeyCredential<AuthenticatorAttestationResponse, ClientRegistrationExtensionOutputs> pkc =
                PublicKeyCredential.parseRegistrationResponseJson(credentialJson);

            RegistrationResult result = relyingParty.finishRegistration(
                FinishRegistrationOptions.builder()
                    .request(request)
                    .response(pkc)
                    .build()
            );

            UserPasskey saved = new UserPasskey();
            saved.setUserId(userId);
            saved.setCredentialId(result.getKeyId().getId().getBase64Url());
            saved.setPublicKeyCose(result.getPublicKeyCose().getBytes());
            saved.setSignCount(result.getSignatureCount());
            saved.setDeviceName(deviceName == null || deviceName.isBlank() ? "Passkey Device" : deviceName.trim());
            return passkeyRepository.save(saved);
        } catch (RegistrationFailedException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Passkey verification failed: " + e.getMessage(), e);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid WebAuthn registration payload: " + e.getMessage(), e);
        }
    }

    /**
     * Step 1 (Login): Returns real WebAuthn AssertionRequest JSON
     * for browser `navigator.credentials.get()`.
     */
    public String startLogin(String email) {
        if (!userRepository.existsByEmailIgnoreCase(email)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found");
        }
        AssertionRequest request = relyingParty.startAssertion(
            StartAssertionOptions.builder()
                .username(email.toLowerCase().trim())
                .userVerification(UserVerificationRequirement.REQUIRED)
                .build()
        );
        try {
            String json = request.toJson();
            redisTemplate.opsForValue().set("qcw:webauthn:auth:" + email.toLowerCase().trim(), json, Duration.ofMinutes(5));
            return json;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to serialize assertion options", e);
        }
    }

    /**
     * Step 2 (Login): Cryptographically verifies the signed challenge against the stored
     * public key, updates signature count (replay protection), and issues a JWT.
     */
    @Transactional
    public Map<String, Object> finishLogin(String email, String credentialJson) {
        String key = "qcw:webauthn:auth:" + email.toLowerCase().trim();
        String requestJson = redisTemplate.opsForValue().get(key);
        if (requestJson == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Login challenge expired or missing");
        }
        redisTemplate.delete(key);

        try {
            AssertionRequest request = AssertionRequest.fromJson(requestJson);
            PublicKeyCredential<AuthenticatorAssertionResponse, ClientAssertionExtensionOutputs> pkc =
                PublicKeyCredential.parseAssertionResponseJson(credentialJson);

            AssertionResult result = relyingParty.finishAssertion(
                FinishAssertionOptions.builder()
                    .request(request)
                    .response(pkc)
                    .build()
            );

            if (!result.isSuccess()) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Passkey signature verification failed");
            }

            // Update signature counter in DB to block cloned/replayed authenticators
            String credId = result.getCredential().getCredentialId().getBase64Url();
            passkeyRepository.findByCredentialId(credId).ifPresent(pk -> {
                pk.setSignCount(result.getSignatureCount());
                pk.setLastUsedAt(Instant.now());
                passkeyRepository.save(pk);
            });

            User user = userRepository.findByEmailIgnoreCase(email)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not found"));
            String accessToken = jwtService.generateAccessToken(user);
            String rawRefresh = jwtService.generateRefreshToken();
            String refreshHash = cryptoService.sha256Hex(rawRefresh);
            long refreshMs = jwtService.getRefreshExpirationMs();

            RefreshToken rt = new RefreshToken();
            rt.setUserId(user.getId());
            rt.setTokenHash(refreshHash);
            rt.setFamilyId(UUID.randomUUID());
            rt.setExpiresAt(Instant.now().plusMillis(refreshMs));
            refreshTokenRepository.save(rt);
            redisTemplate.opsForValue().set("qcw:rt:" + refreshHash, user.getId().toString(), Duration.ofMillis(refreshMs));

            deviceSessionService.recordDeviceLogin(user.getId(), "passkey|" + credId, "WebAuthn Passkey", "local");
            auditLogService.recordEvent(null, user.getId(), "PASSKEY_LOGIN_SUCCESS", "USER", user.getId().toString(), null, "{}");

            return Map.of(
                "accessToken", accessToken,
                "refreshToken", rawRefresh,
                "tokenType", "Bearer",
                "expiresInSeconds", jwtService.getAccessExpirationSeconds(),
                "authMethod", "WEBAUTHN_FIDO2_VERIFIED"
            );
        } catch (AssertionFailedException e) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Passkey assertion failed: " + e.getMessage(), e);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid WebAuthn assertion payload: " + e.getMessage(), e);
        }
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
}
