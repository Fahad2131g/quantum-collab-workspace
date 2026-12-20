package com.qcw.core.rbac;

import com.qcw.core.audit.AuditLog;
import com.qcw.core.audit.AuditLogService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class RbacAuditController {

    private final AuditLogService auditLogService;
    private final AclService aclService;
    private final DeviceSessionService deviceSessionService;

    public RbacAuditController(
        AuditLogService auditLogService,
        AclService aclService,
        DeviceSessionService deviceSessionService
    ) {
        this.auditLogService = auditLogService;
        this.aclService = aclService;
        this.deviceSessionService = deviceSessionService;
    }

    @GetMapping("/audit/project/{projectId}")
    public ResponseEntity<List<AuditLog>> listProjectAudit(@PathVariable UUID projectId) {
        return ResponseEntity.ok(auditLogService.listByProject(projectId));
    }

    @GetMapping("/audit/verify")
    public ResponseEntity<AuditLogService.ChainVerificationResult> verifyAuditChain() {
        return ResponseEntity.ok(auditLogService.verifyChain());
    }

    @PostMapping("/audit/sign-batch")
    public ResponseEntity<AuditLogService.SignedBatchResult> signBatch() {
        return ResponseEntity.ok(auditLogService.signLatestBatch());
    }

    @PostMapping("/audit/verify-signature")
    public ResponseEntity<Map<String, Object>> verifyBatchSignature(@RequestBody VerifySignatureRequest request) {
        boolean valid = auditLogService.verifyBatchSignature(request.batchRootHash(), request.signature());
        return ResponseEntity.ok(Map.of("valid", valid, "algorithm", "ML-DSA-65 (NIST FIPS 204)"));
    }

    @GetMapping("/devices")
    public ResponseEntity<List<UserDevice>> listDevices(Authentication auth) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.ok(deviceSessionService.listDevices(userId));
    }

    @DeleteMapping("/devices/{deviceId}")
    public ResponseEntity<Map<String, String>> revokeDevice(
        Authentication auth,
        @PathVariable UUID deviceId
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        deviceSessionService.revokeDevice(userId, deviceId);
        return ResponseEntity.ok(Map.of("message", "Device revoked"));
    }

    @PostMapping("/acl/check")
    public ResponseEntity<AclService.AclDecision> checkAcl(
        Authentication auth,
        @RequestBody AclCheckRequest request
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.ok(
            aclService.checkPermission(request.projectId(), userId, request.action(), request.resourcePath())
        );
    }

    public record AclCheckRequest(UUID projectId, String action, String resourcePath) {}
    public record VerifySignatureRequest(String batchRootHash, String signature) {}
}
