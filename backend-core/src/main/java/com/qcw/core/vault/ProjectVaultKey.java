package com.qcw.core.vault;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "project_vault_keys")
public class ProjectVaultKey {

    @Id
    @Column(name = "project_id")
    private UUID projectId;

    @Column(name = "kem_algorithm", nullable = false, length = 64)
    private String kemAlgorithm = "ML-KEM-768";

    @Column(name = "kem_public_key_b64", nullable = false)
    private String kemPublicKeyB64;

    @Column(name = "kem_private_key_enc", nullable = false)
    private String kemPrivateKeyEnc;

    @Column(name = "kem_encapsulation_b64", nullable = false)
    private String kemEncapsulationB64;

    @Column(name = "wrapped_dek_b64", nullable = false)
    private String wrappedDekB64;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "rotated_at", nullable = false)
    private Instant rotatedAt = Instant.now();

    public UUID getProjectId() { return projectId; }
    public void setProjectId(UUID projectId) { this.projectId = projectId; }
    public String getKemAlgorithm() { return kemAlgorithm; }
    public void setKemAlgorithm(String kemAlgorithm) { this.kemAlgorithm = kemAlgorithm; }
    public String getKemPublicKeyB64() { return kemPublicKeyB64; }
    public void setKemPublicKeyB64(String kemPublicKeyB64) { this.kemPublicKeyB64 = kemPublicKeyB64; }
    public String getKemPrivateKeyEnc() { return kemPrivateKeyEnc; }
    public void setKemPrivateKeyEnc(String kemPrivateKeyEnc) { this.kemPrivateKeyEnc = kemPrivateKeyEnc; }
    public String getKemEncapsulationB64() { return kemEncapsulationB64; }
    public void setKemEncapsulationB64(String kemEncapsulationB64) { this.kemEncapsulationB64 = kemEncapsulationB64; }
    public String getWrappedDekB64() { return wrappedDekB64; }
    public void setWrappedDekB64(String wrappedDekB64) { this.wrappedDekB64 = wrappedDekB64; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getRotatedAt() { return rotatedAt; }
    public void setRotatedAt(Instant rotatedAt) { this.rotatedAt = rotatedAt; }
}
