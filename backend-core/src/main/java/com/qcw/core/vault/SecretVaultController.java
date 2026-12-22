package com.qcw.core.vault;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/projects/{projectId}/vault")
public class SecretVaultController {

    private final SecretVaultService vaultService;

    public SecretVaultController(SecretVaultService vaultService) {
        this.vaultService = vaultService;
    }

    @GetMapping("/status")
    public ResponseEntity<SecretVaultService.VaultStatusResponse> status(
        Authentication auth,
        @PathVariable UUID projectId
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.ok(vaultService.getVaultStatus(projectId, userId));
    }

    @GetMapping("/secrets")
    public ResponseEntity<List<SecretVaultService.MaskedSecretDto>> listSecrets(
        Authentication auth,
        @PathVariable UUID projectId
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.ok(vaultService.listMaskedSecrets(projectId, userId));
    }

    @PutMapping("/secrets")
    public ResponseEntity<SecretVaultService.MaskedSecretDto> upsertSecret(
        Authentication auth,
        @PathVariable UUID projectId,
        @RequestBody SecretVaultService.UpsertSecretRequest request
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.ok(vaultService.upsertSecret(projectId, userId, request));
    }

    @PostMapping("/secrets/{secretKey}/reveal")
    public ResponseEntity<SecretVaultService.RevealedSecretResponse> revealSecret(
        Authentication auth,
        @PathVariable UUID projectId,
        @PathVariable String secretKey,
        @RequestBody SecretVaultService.RevealRequest request
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.ok(vaultService.revealSecret(projectId, userId, secretKey, request));
    }

    @DeleteMapping("/secrets/{secretKey}")
    public ResponseEntity<Map<String, String>> deleteSecret(
        Authentication auth,
        @PathVariable UUID projectId,
        @PathVariable String secretKey
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        vaultService.deleteSecret(projectId, userId, secretKey);
        return ResponseEntity.ok(Map.of("message", "Secret deleted"));
    }
}
