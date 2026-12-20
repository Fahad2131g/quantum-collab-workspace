package com.qcw.core.audit;

import org.bouncycastle.pqc.crypto.mldsa.MLDSAKeyGenerationParameters;
import org.bouncycastle.pqc.crypto.mldsa.MLDSAKeyPairGenerator;
import org.bouncycastle.pqc.crypto.mldsa.MLDSAParameters;
import org.bouncycastle.pqc.crypto.mldsa.MLDSAPrivateKeyParameters;
import org.bouncycastle.pqc.crypto.mldsa.MLDSAPublicKeyParameters;
import org.bouncycastle.pqc.crypto.mldsa.MLDSASigner;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Real NIST FIPS 204 Post-Quantum ML-DSA-65 batch signer using Bouncy Castle 1.80.
 * Signs audit-log root hashes so tampering is quantum-resistively detectable.
 */
@Service
@Primary
public class MlDsaBatchSigner implements BatchSigner {

    private final MLDSAPrivateKeyParameters privateKey;
    private final MLDSAPublicKeyParameters publicKey;

    public MlDsaBatchSigner() {
        MLDSAKeyPairGenerator keyGen = new MLDSAKeyPairGenerator();
        keyGen.init(new MLDSAKeyGenerationParameters(new SecureRandom(), MLDSAParameters.ml_dsa_65));
        var pair = keyGen.generateKeyPair();
        this.privateKey = (MLDSAPrivateKeyParameters) pair.getPrivate();
        this.publicKey = (MLDSAPublicKeyParameters) pair.getPublic();
    }

    @Override
    public String signBatch(String batchRootHash) {
        try {
            byte[] message = batchRootHash.getBytes(StandardCharsets.UTF_8);
            MLDSASigner signer = new MLDSASigner();
            signer.init(true, privateKey);
            signer.update(message, 0, message.length);
            byte[] sig = signer.generateSignature();
            return Base64.getEncoder().encodeToString(sig);
        } catch (Exception e) {
            throw new IllegalStateException("ML-DSA-65 signing failed", e);
        }
    }

    public boolean verifyBatch(String batchRootHash, String signatureBase64) {
        try {
            byte[] message = batchRootHash.getBytes(StandardCharsets.UTF_8);
            byte[] sig = Base64.getDecoder().decode(signatureBase64);
            MLDSASigner verifier = new MLDSASigner();
            verifier.init(false, publicKey);
            verifier.update(message, 0, message.length);
            return verifier.verifySignature(sig);
        } catch (Exception e) {
            return false;
        }
    }

    public String getPublicKeyBase64() {
        return Base64.getEncoder().encodeToString(publicKey.getEncoded());
    }

    @Override
    public String getAlgorithm() {
        return "ML-DSA-65 (NIST FIPS 204)";
    }
}
