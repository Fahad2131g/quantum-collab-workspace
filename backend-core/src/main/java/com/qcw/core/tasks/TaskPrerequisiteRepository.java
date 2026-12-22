package com.qcw.core.tasks;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.UUID;

public interface TaskPrerequisiteRepository extends JpaRepository<TaskPrerequisite, TaskPrerequisite.Pk> {
    List<TaskPrerequisite> findByTaskId(UUID taskId);
}
