package com.qcw.core.vault;

import com.qcw.core.security.crypto.SecretEncryptionService;
import org.bouncycastle.crypto.SecretWithEncapsulation;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMExtractor;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMGenerator;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMKeyGenerationParameters;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMKeyPairGenerator;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMParameters;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMPrivateKeyParameters;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMPublicKeyParameters;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;

/**
 * Real Post-Quantum Envelope Encryption using Bouncy Castle 1.80:
 * - Key Encapsulation: NIST FIPS 203 ML-KEM-768
 * - Data Encryption: AES-256-GCM with per-project 256-bit DEK
 */
@Service
public class MlKemVaultCryptoService {

    private static final int GCM_IV_LEN = 12;
    private static final int GCM_TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretEncryptionService secretEncryptionService;

    public MlKemVaultCryptoService(SecretEncryptionService secretEncryptionService) {
        this.secretEncryptionService = secretEncryptionService;
    }

    public ProjectVaultKey generateProjectVaultKey(UUID projectId) {
        MLKEMKeyPairGenerator keyGen = new MLKEMKeyPairGenerator();
        keyGen.init(new MLKEMKeyGenerationParameters(RANDOM, MLKEMParameters.ml_kem_768));
        var pair = keyGen.generateKeyPair();
        MLKEMPublicKeyParameters pub = (MLKEMPublicKeyParameters) pair.getPublic();
        MLKEMPrivateKeyParameters priv = (MLKEMPrivateKeyParameters) pair.getPrivate();

        // Generate a random 256-bit project Data Encryption Key (DEK)
        byte[] dek = new byte[32];
        RANDOM.nextBytes(dek);

        // Encapsulate a shared secret with ML-KEM-768 and wrap the DEK
        MLKEMGenerator kemGen = new MLKEMGenerator(RANDOM);
        SecretWithEncapsulation swe = kemGen.generateEncapsulated(pub);
        byte[] sharedSecret = swe.getSecret();
        byte[] encapsulation = swe.getEncapsulation();

        byte[] wrappedDek = aesGcmEncryptRaw(deriveWrappingKey(sharedSecret), dek);

        ProjectVaultKey entity = new ProjectVaultKey();
        entity.setProjectId(projectId);
        entity.setKemAlgorithm("ML-KEM-768");
        entity.setKemPublicKeyB64(Base64.getEncoder().encodeToString(pub.getEncoded()));
        entity.setKemPrivateKeyEnc(secretEncryptionService.encrypt(Base64.getEncoder().encodeToString(priv.getEncoded())));
        entity.setKemEncapsulationB64(Base64.getEncoder().encodeToString(encapsulation));
        entity.setWrappedDekB64(Base64.getEncoder().encodeToString(wrappedDek));
        return entity;
    }

    public byte[] unwrapProjectDek(ProjectVaultKey vaultKey) {
        byte[] privBytes = Base64.getDecoder().decode(secretEncryptionService.decrypt(vaultKey.getKemPrivateKeyEnc()));
        MLKEMPrivateKeyParameters priv = new MLKEMPrivateKeyParameters(MLKEMParameters.ml_kem_768, privBytes);

        byte[] encapsulation = Base64.getDecoder().decode(vaultKey.getKemEncapsulationB64());
        MLKEMExtractor extractor = new MLKEMExtractor(priv);
        byte[] sharedSecret = extractor.extractSecret(encapsulation);

        byte[] wrappedDek = Base64.getDecoder().decode(vaultKey.getWrappedDekB64());
        return aesGcmDecryptRaw(deriveWrappingKey(sharedSecret), wrappedDek);
    }

    public String encryptSecretValue(byte[] projectDek, String plaintext) {
        byte[] encrypted = aesGcmEncryptRaw(projectDek, plaintext.getBytes(StandardCharsets.UTF_8));
        return "mlkem-aesgcm:" + Base64.getEncoder().encodeToString(encrypted);
    }

    public String decryptSecretValue(byte[] projectDek, String storedValue) {
        String rawB64 = storedValue.startsWith("mlkem-aesgcm:")
            ? storedValue.substring("mlkem-aesgcm:".length())
            : storedValue;
        byte[] decrypted = aesGcmDecryptRaw(projectDek, Base64.getDecoder().decode(rawB64));
        return new String(decrypted, StandardCharsets.UTF_8);
    }

    private byte[] deriveWrappingKey(byte[] sharedSecret) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(sharedSecret);
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private byte[] aesGcmEncryptRaw(byte[] keyBytes, byte[] plaintext) {
        try {
            byte[] iv = new byte[GCM_IV_LEN];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(keyBytes, "AES"), new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] ciphertext = cipher.doFinal(plaintext);
            byte[] combined = new byte[iv.length + ciphertext.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(ciphertext, 0, combined, iv.length, ciphertext.length);
            return combined;
        } catch (Exception e) {
            throw new IllegalStateException("AES-256-GCM encryption failed", e);
        }
    }

    private byte[] aesGcmDecryptRaw(byte[] keyBytes, byte[] combined) {
        try {
            byte[] iv = Arrays.copyOfRange(combined, 0, GCM_IV_LEN);
            byte[] ciphertext = Arrays.copyOfRange(combined, GCM_IV_LEN, combined.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(keyBytes, "AES"), new GCMParameterSpec(GCM_TAG_BITS, iv));
            return cipher.doFinal(ciphertext);
        } catch (Exception e) {
            throw new IllegalStateException("AES-256-GCM decryption failed", e);
        }
    }
}
