-- GitHub repository link per project for JGit sync & webhooks
CREATE TABLE project_github_links (
    project_id UUID PRIMARY KEY REFERENCES projects(id) ON DELETE CASCADE,
    repo_full_name VARCHAR(255) NOT NULL,
    repo_url VARCHAR(512) NOT NULL,
    default_branch VARCHAR(128) NOT NULL DEFAULT 'main',
    linked_by UUID REFERENCES users(id) ON DELETE SET NULL,
    last_commit_sha VARCHAR(64),
    last_synced_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_github_links_repo ON project_github_links(repo_full_name);
