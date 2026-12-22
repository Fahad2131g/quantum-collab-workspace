package com.qcw.core.github;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.UUID;

public interface ProjectGitHubLinkRepository extends JpaRepository<ProjectGitHubLink, UUID> {
    List<ProjectGitHubLink> findByRepoFullNameIgnoreCase(String repoFullName);
}
