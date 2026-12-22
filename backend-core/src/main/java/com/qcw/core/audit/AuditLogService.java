package com.qcw.core.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.qcw.core.security.crypto.CryptoService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class AuditLogService {

    private static final String GENESIS_HASH = "0".repeat(64);

    private final AuditLogRepository auditLogRepository;
    private final CryptoService cryptoService;
    private final BatchSigner batchSigner;
    private final ObjectMapper canonicalMapper = new ObjectMapper()
        .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

    public AuditLogService(
        AuditLogRepository auditLogRepository,
        CryptoService cryptoService,
        BatchSigner batchSigner
    ) {
        this.auditLogRepository = auditLogRepository;
        this.cryptoService = cryptoService;
        this.batchSigner = batchSigner;
    }

    @Transactional
    public AuditLog recordEvent(
        UUID projectId,
        UUID actorUserId,
        String action,
        String resourceType,
        String resourceId,
        String ipAddress,
        String detailsJson
    ) {
        String prevHash = auditLogRepository.findTopByOrderByIdDesc()
            .map(AuditLog::getRecordHash)
            .orElse(GENESIS_HASH);

        String safeDetails = canonicalizeJson(detailsJson);
        String payload = prevHash + "|" + projectId + "|" + actorUserId + "|"
            + action + "|" + resourceType + "|" + resourceId + "|" + safeDetails;
        String recordHash = cryptoService.sha256Hex(payload);

        AuditLog entry = new AuditLog();
        entry.setProjectId(projectId);
        entry.setActorUserId(actorUserId);
        entry.setAction(action);
        entry.setResourceType(resourceType);
        entry.setResourceId(resourceId);
        entry.setIpAddress(ipAddress);
        entry.setDetails(safeDetails);
        entry.setPrevHash(prevHash);
        entry.setRecordHash(recordHash);
        return auditLogRepository.save(entry);
    }

    public List<AuditLog> listByProject(UUID projectId) {
        return auditLogRepository.findByProjectIdOrderByIdDesc(projectId);
    }

    public ChainVerificationResult verifyChain() {
        List<AuditLog> logs = auditLogRepository.findAllByOrderByIdAsc();
        String expectedPrev = GENESIS_HASH;
        for (AuditLog entry : logs) {
            if (!expectedPrev.equals(entry.getPrevHash())) {
                return new ChainVerificationResult(false, logs.size(), entry.getId(), "prev_hash mismatch");
            }
            String payload = entry.getPrevHash() + "|" + entry.getProjectId() + "|" + entry.getActorUserId()
                + "|" + entry.getAction() + "|" + entry.getResourceType() + "|" + entry.getResourceId()
                + "|" + canonicalizeJson(entry.getDetails());
            String recomputed = cryptoService.sha256Hex(payload);
            if (!recomputed.equals(entry.getRecordHash())) {
                return new ChainVerificationResult(false, logs.size(), entry.getId(), "record_hash tampered");
            }
            expectedPrev = entry.getRecordHash();
        }
        return new ChainVerificationResult(true, logs.size(), null, "CHAIN_VALID");
    }

    private String canonicalizeJson(String json) {
        if (json == null || json.isBlank()) return "{}";
        try {
            Object parsed = canonicalMapper.readValue(json, Object.class);
            return canonicalMapper.writeValueAsString(parsed);
        } catch (Exception e) {
            return json.trim();
        }
    }

    public SignedBatchResult signLatestBatch() {
        String latestHash = auditLogRepository.findTopByOrderByIdDesc()
            .map(AuditLog::getRecordHash)
            .orElse(GENESIS_HASH);
        String signature = batchSigner.signBatch(latestHash);
        String pubKey = (batchSigner instanceof MlDsaBatchSigner mlDsa) ? mlDsa.getPublicKeyBase64() : null;
        return new SignedBatchResult(latestHash, signature, batchSigner.getAlgorithm(), pubKey);
    }

    public boolean verifyBatchSignature(String batchRootHash, String signatureBase64) {
        if (batchSigner instanceof MlDsaBatchSigner mlDsa) {
            return mlDsa.verifyBatch(batchRootHash, signatureBase64);
        }
        return false;
    }

    public record ChainVerificationResult(boolean valid, int totalRecords, Long brokenAtId, String status) {}
    public record SignedBatchResult(String batchRootHash, String signature, String algorithm, String publicKeyBase64) {}
}
