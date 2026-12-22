package com.qcw.core.tasks;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TaskItemRepository extends JpaRepository<TaskItem, UUID> {
    List<TaskItem> findByProjectIdOrderByCreatedAtDesc(UUID projectId);
    Optional<TaskItem> findByProjectIdAndGithubIssueNumber(UUID projectId, Integer issueNumber);
}
