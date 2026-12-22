package com.qcw.core.tasks;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/projects/{projectId}/tasks")
public class TaskBoardController {

    private final TaskBoardService taskBoardService;

    public TaskBoardController(TaskBoardService taskBoardService) {
        this.taskBoardService = taskBoardService;
    }

    @GetMapping
    public ResponseEntity<List<TaskItem>> listTasks(Authentication auth, @PathVariable UUID projectId) {
        return ResponseEntity.ok(taskBoardService.listTasks(projectId, (UUID) auth.getPrincipal()));
    }

    @PostMapping
    public ResponseEntity<TaskItem> createTask(
        Authentication auth,
        @PathVariable UUID projectId,
        @RequestBody TaskBoardService.CreateTaskRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(taskBoardService.createTask(projectId, (UUID) auth.getPrincipal(), request));
    }

    @PostMapping("/{taskId}/prerequisites")
    public ResponseEntity<TaskPrerequisite> addPrerequisite(
        Authentication auth,
        @PathVariable UUID projectId,
        @PathVariable UUID taskId,
        @RequestBody PrerequisiteRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(taskBoardService.addPrerequisite(projectId, (UUID) auth.getPrincipal(), taskId, request.prerequisiteTaskId()));
    }

    @PatchMapping("/{taskId}/status")
    public ResponseEntity<TaskItem> updateStatus(
        Authentication auth,
        @PathVariable UUID projectId,
        @PathVariable UUID taskId,
        @RequestBody StatusRequest request
    ) {
        return ResponseEntity.ok(taskBoardService.updateStatus(projectId, (UUID) auth.getPrincipal(), taskId, request.status()));
    }

    @PostMapping("/{taskId}/timer/start")
    public ResponseEntity<TaskTimeLog> startTimer(
        Authentication auth,
        @PathVariable UUID projectId,
        @PathVariable UUID taskId
    ) {
        return ResponseEntity.ok(taskBoardService.startTimer(projectId, (UUID) auth.getPrincipal(), taskId));
    }

    @PostMapping("/{taskId}/timer/stop")
    public ResponseEntity<TaskTimeLog> stopTimer(
        Authentication auth,
        @PathVariable UUID projectId,
        @PathVariable UUID taskId
    ) {
        return ResponseEntity.ok(taskBoardService.stopTimer(projectId, (UUID) auth.getPrincipal(), taskId));
    }

    @PostMapping("/{taskId}/sync-github")
    public ResponseEntity<TaskItem> syncGitHub(
        Authentication auth,
        @PathVariable UUID projectId,
        @PathVariable UUID taskId
    ) {
        return ResponseEntity.ok(taskBoardService.pushTaskToGitHubIssue(projectId, (UUID) auth.getPrincipal(), taskId));
    }

    @PostMapping("/import-github-issues")
    public ResponseEntity<List<TaskItem>> importGitHubIssues(
        Authentication auth,
        @PathVariable UUID projectId
    ) {
        return ResponseEntity.ok(taskBoardService.importGitHubIssues(projectId, (UUID) auth.getPrincipal()));
    }

    public record PrerequisiteRequest(UUID prerequisiteTaskId) {}
    public record StatusRequest(String status) {}
}
