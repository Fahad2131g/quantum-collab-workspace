package com.qcw.core.files;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WorkspaceFileRepository extends JpaRepository<WorkspaceFile, UUID> {
    List<WorkspaceFile> findByProjectIdOrderByPathAsc(UUID projectId);
    Optional<WorkspaceFile> findByProjectIdAndPath(UUID projectId, String path);
    List<WorkspaceFile> findByProjectIdAndPathStartingWith(UUID projectId, String prefix);
}
