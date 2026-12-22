package com.qcw.core.tasks;

import jakarta.persistence.*;
import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "task_prerequisites")
@IdClass(TaskPrerequisite.Pk.class)
public class TaskPrerequisite {

    @Id
    @Column(name = "task_id")
    private UUID taskId;

    @Id
    @Column(name = "prerequisite_task_id")
    private UUID prerequisiteTaskId;

    public TaskPrerequisite() {}

    public TaskPrerequisite(UUID taskId, UUID prerequisiteTaskId) {
        this.taskId = taskId;
        this.prerequisiteTaskId = prerequisiteTaskId;
    }

    public UUID getTaskId() { return taskId; }
    public void setTaskId(UUID taskId) { this.taskId = taskId; }
    public UUID getPrerequisiteTaskId() { return prerequisiteTaskId; }
    public void setPrerequisiteTaskId(UUID prerequisiteTaskId) { this.prerequisiteTaskId = prerequisiteTaskId; }

    public static class Pk implements Serializable {
        private UUID taskId;
        private UUID prerequisiteTaskId;

        public Pk() {}
        public Pk(UUID taskId, UUID prerequisiteTaskId) {
            this.taskId = taskId;
            this.prerequisiteTaskId = prerequisiteTaskId;
        }
        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Pk pk)) return false;
            return Objects.equals(taskId, pk.taskId) && Objects.equals(prerequisiteTaskId, pk.prerequisiteTaskId);
        }
        @Override
        public int hashCode() { return Objects.hash(taskId, prerequisiteTaskId); }
    }
}
