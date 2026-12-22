-- Project-level Post-Quantum Secret Vault (ML-KEM-768 + AES-256-GCM)
CREATE TABLE project_vault_keys (
    project_id UUID PRIMARY KEY REFERENCES projects(id) ON DELETE CASCADE,
    kem_algorithm VARCHAR(64) NOT NULL DEFAULT 'ML-KEM-768',
    kem_public_key_b64 TEXT NOT NULL,
    kem_private_key_enc TEXT NOT NULL,
    kem_encapsulation_b64 TEXT NOT NULL,
    wrapped_dek_b64 TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    rotated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE project_secrets (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    project_id UUID NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    secret_key VARCHAR(128) NOT NULL,
    encrypted_value TEXT NOT NULL,
    description VARCHAR(500),
    created_by UUID REFERENCES users(id) ON DELETE SET NULL,
    updated_by UUID REFERENCES users(id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (project_id, secret_key)
);

CREATE INDEX idx_project_secrets_project ON project_secrets(project_id);
