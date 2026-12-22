package com.qcw.core.ide;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.UUID;

public interface FileScanFindingRepository extends JpaRepository<FileScanFinding, UUID> {
    List<FileScanFinding> findByFileIdOrderByVersionNumberDescLineNumberAsc(UUID fileId);
    List<FileScanFinding> findByProjectIdOrderByCreatedAtDesc(UUID projectId);
}
