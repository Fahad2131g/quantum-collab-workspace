package com.qcw.core.tasks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.qcw.core.activity.ActivityEvent;
import com.qcw.core.activity.ActivityEventRepository;
import com.qcw.core.audit.AuditLogService;
import com.qcw.core.auth.UserOAuthAccount;
import com.qcw.core.auth.UserOAuthAccountRepository;
import com.qcw.core.comms.NotificationService;
import com.qcw.core.github.ProjectGitHubLink;
import com.qcw.core.github.ProjectGitHubLinkRepository;
import com.qcw.core.rbac.AclService;
import com.qcw.core.security.crypto.SecretEncryptionService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class TaskBoardService {

    private static final Set<String> VALID_STATUS = Set.of("TODO", "IN_PROGRESS", "REVIEW", "DONE");
    private static final Set<String> VALID_PRIORITY = Set.of("LOW", "MEDIUM", "HIGH", "URGENT");

    private final TaskItemRepository taskRepository;
    private final TaskPrerequisiteRepository prerequisiteRepository;
    private final TaskTimeLogRepository timeLogRepository;
    private final ProjectGitHubLinkRepository gitHubLinkRepository;
    private final UserOAuthAccountRepository oauthAccountRepository;
    private final SecretEncryptionService secretEncryptionService;
    private final AclService aclService;
    private final NotificationService notificationService;
    private final ActivityEventRepository activityRepository;
    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpClient httpClient = HttpClient.newHttpClient();

    public TaskBoardService(
        TaskItemRepository taskRepository,
        TaskPrerequisiteRepository prerequisiteRepository,
        TaskTimeLogRepository timeLogRepository,
        ProjectGitHubLinkRepository gitHubLinkRepository,
        UserOAuthAccountRepository oauthAccountRepository,
        SecretEncryptionService secretEncryptionService,
        AclService aclService,
        NotificationService notificationService,
        ActivityEventRepository activityRepository,
        AuditLogService auditLogService
    ) {
        this.taskRepository = taskRepository;
        this.prerequisiteRepository = prerequisiteRepository;
        this.timeLogRepository = timeLogRepository;
        this.gitHubLinkRepository = gitHubLinkRepository;
        this.oauthAccountRepository = oauthAccountRepository;
        this.secretEncryptionService = secretEncryptionService;
        this.aclService = aclService;
        this.notificationService = notificationService;
        this.activityRepository = activityRepository;
        this.auditLogService = auditLogService;
    }

    public List<TaskItem> listTasks(UUID projectId, UUID userId) {
        requirePermission(projectId, userId, "READ");
        return taskRepository.findByProjectIdOrderByCreatedAtDesc(projectId);
    }

    @Transactional
    public TaskItem createTask(UUID projectId, UUID userId, CreateTaskRequest req) {
        requirePermission(projectId, userId, "WRITE");
        if (req.title() == null || req.title().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Task title is required");
        }
        String priority = req.priority() == null ? "MEDIUM" : req.priority().toUpperCase().trim();
        if (!VALID_PRIORITY.contains(priority)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid priority: " + priority);
        }

        TaskItem task = new TaskItem();
        task.setProjectId(projectId);
        task.setParentTaskId(req.parentTaskId());
        task.setTitle(req.title().trim());
        task.setDescription(req.description());
        task.setStatus("TODO");
        task.setPriority(priority);
        task.setAssigneeId(req.assigneeId());
        task.setLabels(req.labels() == null ? "" : req.labels().trim());
        task.setStartDate(req.startDate());
        task.setDueDate(req.dueDate());
        task.setCreatedBy(userId);
        task = taskRepository.save(task);

        if (req.prerequisiteTaskIds() != null) {
            for (UUID preId : req.prerequisiteTaskIds()) {
                addPrerequisiteInternal(projectId, task.getId(), preId);
            }
        }

        if (req.assigneeId() != null) {
            notificationService.notifyUser(
                req.assigneeId(),
                projectId,
                "TASK_ASSIGNED",
                "New task assigned: " + task.getTitle(),
                "You were assigned to task '" + task.getTitle() + "' (Priority: " + priority + ")."
            );
        }

        recordActivity(projectId, userId, "TASK_CREATED", "{\"taskId\":\"" + task.getId() + "\"}");
        return task;
    }

    @Transactional
    public TaskPrerequisite addPrerequisite(UUID projectId, UUID userId, UUID taskId, UUID prerequisiteTaskId) {
        requirePermission(projectId, userId, "WRITE");
        return addPrerequisiteInternal(projectId, taskId, prerequisiteTaskId);
    }

    /**
     * Enforces Task Prerequisites Lock:
     * Moving a task to IN_PROGRESS, REVIEW, or DONE is BLOCKED (HTTP 423 Locked)
     * until every prerequisite task has status = DONE.
     */
    @Transactional
    public TaskItem updateStatus(UUID projectId, UUID userId, UUID taskId, String newStatusRaw) {
        requirePermission(projectId, userId, "WRITE");
        String newStatus = newStatusRaw == null ? "" : newStatusRaw.toUpperCase().trim();
        if (!VALID_STATUS.contains(newStatus)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid status: " + newStatusRaw);
        }

        TaskItem task = getTaskInProject(projectId, taskId);
        if (!"TODO".equals(newStatus)) {
            List<TaskPrerequisite> prereqs = prerequisiteRepository.findByTaskId(taskId);
            for (TaskPrerequisite p : prereqs) {
                TaskItem blocker = taskRepository.findById(p.getPrerequisiteTaskId()).orElse(null);
                if (blocker != null && !"DONE".equals(blocker.getStatus())) {
                    throw new ResponseStatusException(
                        HttpStatus.LOCKED,
                        "PREREQUISITE_LOCKED: Complete prerequisite task '" + blocker.getTitle() + "' first (status: " + blocker.getStatus() + ")"
                    );
                }
            }
        }

        task.setStatus(newStatus);
        task.setUpdatedAt(Instant.now());
        task = taskRepository.save(task);

        if ("DONE".equals(newStatus)) {
            recordActivity(projectId, userId, "TASK_COMPLETED", "{\"taskId\":\"" + task.getId() + "\"}");
            auditLogService.recordEvent(projectId, userId, "TASK_COMPLETED", "TASK", task.getId().toString(), null, "{}");
        }
        return task;
    }

    @Transactional
    public TaskTimeLog startTimer(UUID projectId, UUID userId, UUID taskId) {
        requirePermission(projectId, userId, "WRITE");
        getTaskInProject(projectId, taskId);
        var active = timeLogRepository.findByTaskIdAndUserIdAndEndedAtIsNull(taskId, userId);
        if (active.isPresent()) {
            return active.get();
        }
        TaskTimeLog log = new TaskTimeLog();
        log.setTaskId(taskId);
        log.setUserId(userId);
        log.setStartedAt(Instant.now());
        return timeLogRepository.save(log);
    }

    @Transactional
    public TaskTimeLog stopTimer(UUID projectId, UUID userId, UUID taskId) {
        requirePermission(projectId, userId, "WRITE");
        getTaskInProject(projectId, taskId);
        TaskTimeLog log = timeLogRepository.findByTaskIdAndUserIdAndEndedAtIsNull(taskId, userId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "No active timer for this task"));
        Instant now = Instant.now();
        long seconds = Math.max(1L, Duration.between(log.getStartedAt(), now).getSeconds());
        log.setEndedAt(now);
        log.setDurationSeconds(seconds);
        log = timeLogRepository.save(log);

        recordActivity(projectId, userId, "TASK_TIME_LOGGED", "{\"taskId\":\"" + taskId + "\",\"seconds\":" + seconds + "}");
        return log;
    }

    @Transactional
    public TaskItem pushTaskToGitHubIssue(UUID projectId, UUID userId, UUID taskId) {
        requirePermission(projectId, userId, "WRITE");
        TaskItem task = getTaskInProject(projectId, taskId);
        ProjectGitHubLink link = gitHubLinkRepository.findById(projectId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Link a GitHub repository first"));
        String token = getGitHubToken(userId);

        try {
            String state = "DONE".equals(task.getStatus()) ? "closed" : "open";
            if (task.getGithubIssueNumber() == null) {
                String body = objectMapper.writeValueAsString(Map.of(
                    "title", task.getTitle(),
                    "body", task.getDescription() == null ? "" : task.getDescription()
                ));
                HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create("https://api.github.com/repos/" + link.getRepoFullName() + "/issues"))
                    .header("Authorization", "Bearer " + token)
                    .header("Accept", "application/vnd.github+json")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
                HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
                if (res.statusCode() >= 400) {
                    throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub issue create failed: " + res.body());
                }
                JsonNode json = objectMapper.readTree(res.body());
                task.setGithubIssueNumber(json.path("number").asInt());
                task.setGithubIssueUrl(json.path("html_url").asText());
            } else {
                String body = objectMapper.writeValueAsString(Map.of(
                    "title", task.getTitle(),
                    "body", task.getDescription() == null ? "" : task.getDescription(),
                    "state", state
                ));
                HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create("https://api.github.com/repos/" + link.getRepoFullName() + "/issues/" + task.getGithubIssueNumber()))
                    .header("Authorization", "Bearer " + token)
                    .header("Accept", "application/vnd.github+json")
                    .header("Content-Type", "application/json")
                    .method("PATCH", HttpRequest.BodyPublishers.ofString(body))
                    .build();
                HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
                if (res.statusCode() >= 400) {
                    throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub issue update failed: " + res.body());
                }
            }
            task.setUpdatedAt(Instant.now());
            return taskRepository.save(task);
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub issue sync error: " + e.getMessage(), e);
        }
    }

    @Transactional
    public List<TaskItem> importGitHubIssues(UUID projectId, UUID userId) {
        requirePermission(projectId, userId, "WRITE");
        ProjectGitHubLink link = gitHubLinkRepository.findById(projectId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Link a GitHub repository first"));
        String token = getGitHubToken(userId);

        try {
            HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("https://api.github.com/repos/" + link.getRepoFullName() + "/issues?state=all&per_page=30"))
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/vnd.github+json")
                .GET()
                .build();
            HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() >= 400) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub issues fetch failed: " + res.body());
            }
            JsonNode arr = objectMapper.readTree(res.body());
            if (arr.isArray()) {
                for (JsonNode issue : arr) {
                    if (issue.has("pull_request")) continue; // Skip PRs
                    int num = issue.path("number").asInt();
                    TaskItem item = taskRepository.findByProjectIdAndGithubIssueNumber(projectId, num)
                        .orElseGet(() -> {
                            TaskItem t = new TaskItem();
                            t.setProjectId(projectId);
                            t.setGithubIssueNumber(num);
                            t.setCreatedBy(userId);
                            return t;
                        });
                    item.setTitle(issue.path("title").asText());
                    item.setDescription(issue.path("body").asText(""));
                    item.setGithubIssueUrl(issue.path("html_url").asText());
                    item.setStatus("closed".equals(issue.path("state").asText()) ? "DONE" : "TODO");
                    item.setUpdatedAt(Instant.now());
                    taskRepository.save(item);
                }
            }
            return taskRepository.findByProjectIdOrderByCreatedAtDesc(projectId);
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub issues import error: " + e.getMessage(), e);
        }
    }

    private TaskPrerequisite addPrerequisiteInternal(UUID projectId, UUID taskId, UUID prerequisiteTaskId) {
        if (taskId.equals(prerequisiteTaskId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A task cannot depend on itself");
        }
        getTaskInProject(projectId, taskId);
        getTaskInProject(projectId, prerequisiteTaskId);
        return prerequisiteRepository.save(new TaskPrerequisite(taskId, prerequisiteTaskId));
    }

    private TaskItem getTaskInProject(UUID projectId, UUID taskId) {
        TaskItem t = taskRepository.findById(taskId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Task not found"));
        if (!t.getProjectId().equals(projectId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Task does not belong to this project");
        }
        return t;
    }

    private String getGitHubToken(UUID userId) {
        UserOAuthAccount account = oauthAccountRepository.findByUserIdAndProvider(userId, "GITHUB")
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Sign in with GitHub first"));
        return secretEncryptionService.decrypt(account.getAccessTokenEncrypted());
    }

    private void requirePermission(UUID projectId, UUID userId, String action) {
        var decision = aclService.checkPermission(projectId, userId, action, "tasks");
        if (!decision.allowed()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, decision.reason());
        }
    }

    private void recordActivity(UUID projectId, UUID userId, String eventType, String metadata) {
        ActivityEvent e = new ActivityEvent();
        e.setProjectId(projectId);
        e.setUserId(userId);
        e.setEventType(eventType);
        e.setMetadata(metadata);
        activityRepository.save(e);
    }

    public record CreateTaskRequest(
        String title,
        String description,
        String priority,
        UUID assigneeId,
        UUID parentTaskId,
        String labels,
        Instant startDate,
        Instant dueDate,
        List<UUID> prerequisiteTaskIds
    ) {}
}
