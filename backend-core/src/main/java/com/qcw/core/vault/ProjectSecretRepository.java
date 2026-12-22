package com.qcw.core.vault;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProjectSecretRepository extends JpaRepository<ProjectSecret, UUID> {
    List<ProjectSecret> findByProjectIdOrderBySecretKeyAsc(UUID projectId);
    Optional<ProjectSecret> findByProjectIdAndSecretKey(UUID projectId, String secretKey);
}
