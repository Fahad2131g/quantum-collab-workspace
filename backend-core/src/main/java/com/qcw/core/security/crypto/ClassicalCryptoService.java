package com.qcw.core.security.crypto;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

@Service
public class ClassicalCryptoService implements CryptoService {

    @Value("${qcw.security.pqc.enabled:false}")
    private boolean pqcEnabled;

    @Value("${qcw.security.pqc.kem-algorithm:X25519}")
    private String kemAlgorithm;

    @Value("${qcw.security.pqc.sig-algorithm:ECDSA-P256}")
    private String sigAlgorithm;

    @Override
    public String getActiveKeyExchangeAlgorithm() {
        return kemAlgorithm;
    }

    @Override
    public String getActiveSignatureAlgorithm() {
        return sigAlgorithm;
    }

    @Override
    public boolean isPostQuantumEnabled() {
        return pqcEnabled;
    }

    @Override
    public String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm not available", e);
        }
    }
}
