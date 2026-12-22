package com.qcw.core.ide;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.UUID;

public interface LineCommentRepository extends JpaRepository<LineComment, UUID> {
    List<LineComment> findByFileIdOrderByLineNumberAscCreatedAtAsc(UUID fileId);
    List<LineComment> findByProjectIdOrderByCreatedAtDesc(UUID projectId);
}
