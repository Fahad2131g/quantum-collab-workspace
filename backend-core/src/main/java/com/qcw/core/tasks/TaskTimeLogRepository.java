package com.qcw.core.tasks;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TaskTimeLogRepository extends JpaRepository<TaskTimeLog, UUID> {
    List<TaskTimeLog> findByTaskIdOrderByStartedAtDesc(UUID taskId);
    Optional<TaskTimeLog> findByTaskIdAndUserIdAndEndedAtIsNull(UUID taskId, UUID userId);
}
