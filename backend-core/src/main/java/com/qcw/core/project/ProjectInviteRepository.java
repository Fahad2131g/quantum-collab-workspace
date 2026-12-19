package com.qcw.core.project;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;
import java.util.UUID;

public interface ProjectInviteRepository extends JpaRepository<ProjectInvite, UUID> {
    Optional<ProjectInvite> findByTokenHash(String tokenHash);
}
