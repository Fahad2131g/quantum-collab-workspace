package com.qcw.core.audit;

/**
 * Clean interface for signing batches of audit-log hashes.
 * Current implementation uses SHA-256 HMAC/digest placeholder.
 * In FYP-2 (Phase 11), plug in ML-DSA (Dilithium) via Bouncy Castle / liboqs here.
 */
public interface BatchSigner {

    String signBatch(String batchRootHash);

    String getAlgorithm();
}
