package com.qcw.core.vault;

import com.qcw.core.audit.AuditLogService;
import com.qcw.core.auth.TotpService;
import com.qcw.core.auth.User;
import com.qcw.core.auth.UserRepository;
import com.qcw.core.rbac.AclService;
import com.qcw.core.security.crypto.CryptoService;
import com.qcw.core.security.crypto.SecretEncryptionService;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class SecretVaultService {

    private final ProjectVaultKeyRepository vaultKeyRepository;
    private final ProjectSecretRepository secretRepository;
    private final MlKemVaultCryptoService kemCryptoService;
    private final AclService aclService;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final TotpService totpService;
    private final SecretEncryptionService secretEncryptionService;
    private final AuditLogService auditLogService;
    private final CryptoService cryptoService;

    public SecretVaultService(
        ProjectVaultKeyRepository vaultKeyRepository,
        ProjectSecretRepository secretRepository,
        MlKemVaultCryptoService kemCryptoService,
        AclService aclService,
        UserRepository userRepository,
        PasswordEncoder passwordEncoder,
        TotpService totpService,
        SecretEncryptionService secretEncryptionService,
        AuditLogService auditLogService,
        CryptoService cryptoService
    ) {
        this.vaultKeyRepository = vaultKeyRepository;
        this.secretRepository = secretRepository;
        this.kemCryptoService = kemCryptoService;
        this.aclService = aclService;
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.totpService = totpService;
        this.secretEncryptionService = secretEncryptionService;
        this.auditLogService = auditLogService;
        this.cryptoService = cryptoService;
    }

    @Transactional
    public VaultStatusResponse getVaultStatus(UUID projectId, UUID userId) {
        requirePermission(projectId, userId, "READ");
        ProjectVaultKey key = getOrCreateVaultKey(projectId);
        int count = secretRepository.findByProjectIdOrderBySecretKeyAsc(projectId).size();
        return new VaultStatusResponse(
            projectId,
            key.getKemAlgorithm() + " (NIST FIPS 203) + AES-256-GCM",
            cryptoService.sha256Hex(key.getKemPublicKeyB64()).substring(0, 24),
            count,
            key.getRotatedAt()
        );
    }

    public List<MaskedSecretDto> listMaskedSecrets(UUID projectId, UUID userId) {
        requirePermission(projectId, userId, "READ");
        return secretRepository.findByProjectIdOrderBySecretKeyAsc(projectId).stream()
            .map(s -> new MaskedSecretDto(
                s.getId(),
                s.getSecretKey(),
                "********",
                s.getDescription(),
                s.getUpdatedAt()
            ))
            .toList();
    }

    @Transactional
    public MaskedSecretDto upsertSecret(UUID projectId, UUID userId, UpsertSecretRequest req) {
        requirePermission(projectId, userId, "WRITE");
        String keyName = normalizeKey(req.secretKey());
        if (req.value() == null || req.value().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Secret value cannot be empty");
        }

        ProjectVaultKey vaultKey = getOrCreateVaultKey(projectId);
        byte[] dek = kemCryptoService.unwrapProjectDek(vaultKey);
        String encryptedVal = kemCryptoService.encryptSecretValue(dek, req.value());

        ProjectSecret secret = secretRepository.findByProjectIdAndSecretKey(projectId, keyName)
            .orElseGet(() -> {
                ProjectSecret s = new ProjectSecret();
                s.setProjectId(projectId);
                s.setSecretKey(keyName);
                s.setCreatedBy(userId);
                return s;
            });

        secret.setEncryptedValue(encryptedVal);
        secret.setDescription(req.description());
        secret.setUpdatedBy(userId);
        secret.setUpdatedAt(Instant.now());
        secret = secretRepository.save(secret);

        auditLogService.recordEvent(
            projectId,
            userId,
            "SECRET_UPSERTED",
            "VAULT_SECRET",
            secret.getId().toString(),
            null,
            "{\"secretKey\":\"" + keyName + "\"}"
        );

        return new MaskedSecretDto(
            secret.getId(),
            secret.getSecretKey(),
            maskPreview(req.value()),
            secret.getDescription(),
            secret.getUpdatedAt()
        );
    }

    @Transactional
    public RevealedSecretResponse revealSecret(UUID projectId, UUID userId, String secretKeyRaw, RevealRequest req) {
        requirePermission(projectId, userId, "MANAGE_MEMBERS");
        verifyReAuth(userId, req);

        String keyName = normalizeKey(secretKeyRaw);
        ProjectSecret secret = secretRepository.findByProjectIdAndSecretKey(projectId, keyName)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Secret not found: " + keyName));

        ProjectVaultKey vaultKey = getOrCreateVaultKey(projectId);
        byte[] dek = kemCryptoService.unwrapProjectDek(vaultKey);
        String plaintext = kemCryptoService.decryptSecretValue(dek, secret.getEncryptedValue());

        auditLogService.recordEvent(
            projectId,
            userId,
            "SECRET_REVEALED",
            "VAULT_SECRET",
            secret.getId().toString(),
            null,
            "{\"secretKey\":\"" + keyName + "\"}"
        );

        return new RevealedSecretResponse(keyName, plaintext, vaultKey.getKemAlgorithm() + " + AES-256-GCM");
    }

    @Transactional
    public void deleteSecret(UUID projectId, UUID userId, String secretKeyRaw) {
        requirePermission(projectId, userId, "MANAGE_MEMBERS");
        String keyName = normalizeKey(secretKeyRaw);
        ProjectSecret secret = secretRepository.findByProjectIdAndSecretKey(projectId, keyName)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Secret not found: " + keyName));
        secretRepository.delete(secret);

        auditLogService.recordEvent(
            projectId,
            userId,
            "SECRET_DELETED",
            "VAULT_SECRET",
            secret.getId().toString(),
            null,
            "{\"secretKey\":\"" + keyName + "\"}"
        );
    }

    private ProjectVaultKey getOrCreateVaultKey(UUID projectId) {
        return vaultKeyRepository.findById(projectId)
            .orElseGet(() -> vaultKeyRepository.save(kemCryptoService.generateProjectVaultKey(projectId)));
    }

    private void verifyReAuth(UUID userId, RevealRequest req) {
        if (req == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Re-authentication (password or TOTP) required to reveal secrets");
        }
        User user = userRepository.findById(userId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));

        boolean passwordOk = req.password() != null && user.getPasswordHash() != null
            && passwordEncoder.matches(req.password(), user.getPasswordHash());

        boolean totpOk = req.totpCode() != null && user.isTotpEnabled()
            && totpService.verifyCode(secretEncryptionService.decrypt(user.getTotpSecretEncrypted()), req.totpCode().trim());

        if (!passwordOk && !totpOk) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Re-authentication failed: invalid password or TOTP code");
        }
    }

    private void requirePermission(UUID projectId, UUID userId, String action) {
        AclService.AclDecision decision = aclService.checkPermission(projectId, userId, action, ".env");
        if (!decision.allowed()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, decision.reason());
        }
    }

    private String normalizeKey(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Secret key is required");
        }
        String normalized = raw.trim().toUpperCase().replaceAll("[^A-Z0-9_]", "_");
        if (normalized.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid secret key");
        }
        return normalized;
    }

    private String maskPreview(String val) {
        if (val.length() <= 4) return "****";
        return "****" + val.substring(val.length() - 4);
    }

    public record UpsertSecretRequest(String secretKey, String value, String description) {}
    public record RevealRequest(String password, String totpCode) {}
    public record MaskedSecretDto(UUID id, String secretKey, String maskedValue, String description, Instant updatedAt) {}
    public record RevealedSecretResponse(String secretKey, String value, String encryptionScheme) {}
    public record VaultStatusResponse(
        UUID projectId,
        String algorithm,
        String publicKeyFingerprint,
        int secretCount,
        Instant rotatedAt
    ) {}
}
