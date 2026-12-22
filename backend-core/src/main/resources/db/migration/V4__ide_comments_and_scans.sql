-- Line-level code comments and automatic secret/SAST scan findings
CREATE TABLE line_comments (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    project_id UUID NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    file_id UUID NOT NULL REFERENCES workspace_files(id) ON DELETE CASCADE,
    parent_comment_id UUID REFERENCES line_comments(id) ON DELETE CASCADE,
    line_number INT NOT NULL CHECK (line_number >= 1),
    body TEXT NOT NULL,
    author_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    resolved BOOLEAN NOT NULL DEFAULT FALSE,
    resolved_by UUID REFERENCES users(id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_line_comments_file ON line_comments(file_id, line_number);

CREATE TABLE file_scan_findings (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    project_id UUID NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    file_id UUID NOT NULL REFERENCES workspace_files(id) ON DELETE CASCADE,
    version_number INT NOT NULL,
    category VARCHAR(32) NOT NULL CHECK (category IN ('SECRET', 'SAST')),
    severity VARCHAR(16) NOT NULL CHECK (severity IN ('CRITICAL', 'HIGH', 'MEDIUM', 'LOW')),
    rule_id VARCHAR(64) NOT NULL,
    line_number INT NOT NULL,
    message VARCHAR(500) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_file_scan_findings_file ON file_scan_findings(file_id, version_number DESC);
