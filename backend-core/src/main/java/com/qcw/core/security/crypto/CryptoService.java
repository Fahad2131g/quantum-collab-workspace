package com.qcw.core.security.crypto;

/**
 * Crypto-agility interface for transport and key-exchange protection.
 * Current implementation uses classical TLS/SHA-256.
 * In FYP-2 (Phase 11), plug in Hybrid X25519 + ML-KEM and ML-DSA here
 * without changing auth, vault, or audit callers.
 */
public interface CryptoService {

    String getActiveKeyExchangeAlgorithm();

    String getActiveSignatureAlgorithm();

    boolean isPostQuantumEnabled();

    String sha256Hex(String input);
}
