package com.qcw.core.github;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.qcw.core.activity.ActivityEvent;
import com.qcw.core.activity.ActivityEventRepository;
import com.qcw.core.audit.AuditLogService;
import com.qcw.core.auth.User;
import com.qcw.core.auth.UserOAuthAccount;
import com.qcw.core.auth.UserOAuthAccountRepository;
import com.qcw.core.auth.UserRepository;
import com.qcw.core.files.MinioStorageService;
import com.qcw.core.files.WorkspaceFile;
import com.qcw.core.files.WorkspaceFileRepository;
import com.qcw.core.files.WorkspaceFileService;
import com.qcw.core.rbac.AclService;
import com.qcw.core.security.crypto.SecretEncryptionService;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class GitHubSyncService {

    private final ProjectGitHubLinkRepository linkRepository;
    private final UserOAuthAccountRepository oauthAccountRepository;
    private final UserRepository userRepository;
    private final WorkspaceFileService workspaceFileService;
    private final WorkspaceFileRepository workspaceFileRepository;
    private final MinioStorageService minioStorageService;
    private final AclService aclService;
    private final SecretEncryptionService secretEncryptionService;
    private final AuditLogService auditLogService;
    private final ActivityEventRepository activityRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpClient httpClient = HttpClient.newHttpClient();

    @Value("${qcw.github.webhook-secret:dev-webhook-secret}")
    private String webhookSecret;

    public GitHubSyncService(
        ProjectGitHubLinkRepository linkRepository,
        UserOAuthAccountRepository oauthAccountRepository,
        UserRepository userRepository,
        WorkspaceFileService workspaceFileService,
        WorkspaceFileRepository workspaceFileRepository,
        MinioStorageService minioStorageService,
        AclService aclService,
        SecretEncryptionService secretEncryptionService,
        AuditLogService auditLogService,
        ActivityEventRepository activityRepository
    ) {
        this.linkRepository = linkRepository;
        this.oauthAccountRepository = oauthAccountRepository;
        this.userRepository = userRepository;
        this.workspaceFileService = workspaceFileService;
        this.workspaceFileRepository = workspaceFileRepository;
        this.minioStorageService = minioStorageService;
        this.aclService = aclService;
        this.secretEncryptionService = secretEncryptionService;
        this.auditLogService = auditLogService;
        this.activityRepository = activityRepository;
    }

    public ProjectGitHubLink getLink(UUID projectId, UUID userId) {
        requirePermission(projectId, userId, "READ");
        return linkRepository.findById(projectId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No GitHub repository linked to this project"));
    }

    @Transactional
    public ImportResult importRepo(UUID projectId, UUID userId, String repoFullNameRaw, String branchRaw) {
        requirePermission(projectId, userId, "WRITE");
        String repoFullName = sanitizeRepoName(repoFullNameRaw);
        String branch = (branchRaw == null || branchRaw.isBlank()) ? "main" : branchRaw.trim();
        String token = getGitHubToken(userId);
        String cloneUrl = "https://github.com/" + repoFullName + ".git";

        Path tempDir = null;
        try {
            tempDir = Files.createTempDirectory("qcw-clone-");
            int importedCount = 0;
            String headSha;

            try (Git git = Git.cloneRepository()
                .setURI(cloneUrl)
                .setDirectory(tempDir.toFile())
                .setBranch(branch)
                .setDepth(1)
                .setCredentialsProvider(new UsernamePasswordCredentialsProvider("x-access-token", token))
                .call()) {

                RevCommit head = git.log().setMaxCount(1).call().iterator().next();
                headSha = head.getName();

                final Path cloneRoot = tempDir;
                List<Path> files = Files.walk(cloneRoot)
                    .filter(Files::isRegularFile)
                    .filter(p -> !cloneRoot.relativize(p).toString().replace("\\", "/").startsWith(".git/"))
                    .filter(p -> !cloneRoot.relativize(p).toString().equals(".git"))
                    .toList();

                for (Path filePath : files) {
                    String relPath = tempDir.relativize(filePath).toString().replace("\\", "/");
                    byte[] bytes = Files.readAllBytes(filePath);
                    if (bytes.length > 5_000_000) {
                        continue; // Skip >5MB binaries during workspace import
                    }
                    workspaceFileService.saveFile(projectId, userId, relPath, bytes, "application/octet-stream");
                    importedCount++;
                }
            }

            ProjectGitHubLink link = linkRepository.findById(projectId).orElseGet(ProjectGitHubLink::new);
            link.setProjectId(projectId);
            link.setRepoFullName(repoFullName);
            link.setRepoUrl("https://github.com/" + repoFullName);
            link.setDefaultBranch(branch);
            link.setLinkedBy(userId);
            link.setLastCommitSha(headSha);
            link.setLastSyncedAt(Instant.now());
            linkRepository.save(link);

            recordActivity(projectId, userId, "GITHUB_REPO_IMPORTED", "{\"repo\":\"" + repoFullName + "\",\"files\":" + importedCount + "}");
            auditLogService.recordEvent(projectId, userId, "GITHUB_REPO_IMPORTED", "GITHUB", repoFullName, null, "{\"files\":" + importedCount + "}");

            return new ImportResult(projectId, repoFullName, branch, headSha, importedCount);
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "JGit clone/import failed: " + e.getMessage(), e);
        } finally {
            deleteTempDir(tempDir);
        }
    }

    @Transactional
    public PushResult commitAndPush(UUID projectId, UUID userId, String commitMessage, String branchRaw) {
        requirePermission(projectId, userId, "WRITE");
        ProjectGitHubLink link = linkRepository.findById(projectId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Link/import a GitHub repo first"));

        String targetBranch = (branchRaw == null || branchRaw.isBlank()) ? link.getDefaultBranch() : branchRaw.trim();
        String message = (commitMessage == null || commitMessage.isBlank()) ? "Update from Quantum Workspace" : commitMessage.trim();
        String token = getGitHubToken(userId);
        User user = userRepository.findById(userId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));

        Path tempDir = null;
        try {
            tempDir = Files.createTempDirectory("qcw-push-");
            var creds = new UsernamePasswordCredentialsProvider("x-access-token", token);

            try (Git git = Git.cloneRepository()
                .setURI(link.getRepoUrl() + ".git")
                .setDirectory(tempDir.toFile())
                .setCredentialsProvider(creds)
                .call()) {

                boolean branchExists = git.branchList().call().stream()
                    .anyMatch(ref -> ref.getName().endsWith("/" + targetBranch));
                if (!branchExists) {
                    git.checkout().setCreateBranch(true).setName(targetBranch).call();
                } else {
                    git.checkout().setName(targetBranch).call();
                }

                List<WorkspaceFile> files = workspaceFileRepository.findByProjectIdOrderByPathAsc(projectId);
                for (WorkspaceFile f : files) {
                    if (f.isFolder() || f.getMinioObjectKey() == null) {
                        continue;
                    }
                    Path dest = tempDir.resolve(f.getPath()).normalize();
                    if (!dest.startsWith(tempDir)) {
                        continue;
                    }
                    Files.createDirectories(dest.getParent());
                    Files.write(dest, minioStorageService.getBytes(f.getMinioObjectKey()));
                }

                git.add().addFilepattern(".").call();
                RevCommit commit = git.commit()
                    .setMessage(message)
                    .setAuthor(user.getFullName(), user.getEmail())
                    .call();

                git.push()
                    .setCredentialsProvider(creds)
                    .setRemote("origin")
                    .add(targetBranch)
                    .call();

                String commitSha = commit.getName();
                link.setLastCommitSha(commitSha);
                link.setLastSyncedAt(Instant.now());
                linkRepository.save(link);

                recordActivity(projectId, userId, "GITHUB_PUSHED", "{\"repo\":\"" + link.getRepoFullName() + "\",\"branch\":\"" + targetBranch + "\",\"sha\":\"" + commitSha + "\"}");
                auditLogService.recordEvent(projectId, userId, "GITHUB_PUSHED", "GITHUB", commitSha, null, "{\"branch\":\"" + targetBranch + "\"}");

                return new PushResult(link.getRepoFullName(), targetBranch, commitSha, message);
            }
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "JGit commit/push failed: " + e.getMessage(), e);
        } finally {
            deleteTempDir(tempDir);
        }
    }

    @Transactional
    public Map<String, Object> createPullRequest(UUID projectId, UUID userId, CreatePrRequest req) {
        requirePermission(projectId, userId, "WRITE");
        ProjectGitHubLink link = linkRepository.findById(projectId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Link/import a GitHub repo first"));
        String token = getGitHubToken(userId);

        try {
            String base = (req.baseBranch() == null || req.baseBranch().isBlank()) ? link.getDefaultBranch() : req.baseBranch().trim();
            String payload = objectMapper.writeValueAsString(Map.of(
                "title", req.title(),
                "head", req.headBranch(),
                "base", base,
                "body", req.body() == null ? "Created via Quantum-Secure Collaborative Workspace" : req.body()
            ));

            HttpRequest httpReq = HttpRequest.newBuilder()
                .uri(URI.create("https://api.github.com/repos/" + link.getRepoFullName() + "/pulls"))
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/vnd.github+json")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload))
                .build();

            HttpResponse<String> res = httpClient.send(httpReq, HttpResponse.BodyHandlers.ofString());
            JsonNode json = objectMapper.readTree(res.body());
            if (res.statusCode() >= 400) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub PR failed: " + json.path("message").asText(res.body()));
            }

            long prNumber = json.path("number").asLong();
            String prUrl = json.path("html_url").asText();
            recordActivity(projectId, userId, "GITHUB_PR_CREATED", "{\"repo\":\"" + link.getRepoFullName() + "\",\"pr\":" + prNumber + "}");
            auditLogService.recordEvent(projectId, userId, "GITHUB_PR_CREATED", "GITHUB_PR", String.valueOf(prNumber), null, "{\"url\":\"" + prUrl + "\"}");

            return Map.of("number", prNumber, "url", prUrl, "state", json.path("state").asText("open"));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub PR creation error: " + e.getMessage(), e);
        }
    }

    @Transactional
    public Map<String, Object> processWebhook(String eventType, String signatureHeader, String rawPayload) {
        if (!verifyHmacSha256(signatureHeader, rawPayload)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid GitHub HMAC-SHA256 webhook signature");
        }

        try {
            JsonNode root = objectMapper.readTree(rawPayload);
            String repoFullName = root.path("repository").path("full_name").asText("");
            List<ProjectGitHubLink> links = repoFullName.isBlank()
                ? List.of()
                : linkRepository.findByRepoFullNameIgnoreCase(repoFullName);

            for (ProjectGitHubLink link : links) {
                recordActivity(
                    link.getProjectId(),
                    link.getLinkedBy(),
                    "GITHUB_WEBHOOK_" + (eventType == null ? "EVENT" : eventType.toUpperCase()),
                    "{\"repo\":\"" + repoFullName + "\"}"
                );
                auditLogService.recordEvent(
                    link.getProjectId(),
                    link.getLinkedBy(),
                    "GITHUB_WEBHOOK_VERIFIED",
                    "GITHUB_WEBHOOK",
                    repoFullName,
                    null,
                    "{\"event\":\"" + eventType + "\"}"
                );
            }

            return Map.of(
                "verified", true,
                "event", eventType == null ? "unknown" : eventType,
                "repository", repoFullName,
                "linkedProjectsNotified", links.size()
            );
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid webhook JSON payload", e);
        }
    }

    public boolean verifyHmacSha256(String signatureHeader, String payload) {
        if (signatureHeader == null || !signatureHeader.startsWith("sha256=")) {
            return false;
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(webhookSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] expectedBytes = ("sha256=" + HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8))))
                .getBytes(StandardCharsets.UTF_8);
            byte[] actualBytes = signatureHeader.trim().getBytes(StandardCharsets.UTF_8);
            return MessageDigest.isEqual(expectedBytes, actualBytes);
        } catch (Exception e) {
            return false;
        }
    }

    private String getGitHubToken(UUID userId) {
        UserOAuthAccount account = oauthAccountRepository.findByUserIdAndProvider(userId, "GITHUB")
            .orElseThrow(() -> new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "GitHub account is not linked. Sign in with GitHub first."
            ));
        return secretEncryptionService.decrypt(account.getAccessTokenEncrypted());
    }

    private void requirePermission(UUID projectId, UUID userId, String action) {
        AclService.AclDecision decision = aclService.checkPermission(projectId, userId, action, "github");
        if (!decision.allowed()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, decision.reason());
        }
    }

    private void recordActivity(UUID projectId, UUID userId, String eventType, String metadata) {
        ActivityEvent event = new ActivityEvent();
        event.setProjectId(projectId);
        event.setUserId(userId);
        event.setEventType(eventType);
        event.setMetadata(metadata);
        activityRepository.save(event);
    }

    private String sanitizeRepoName(String raw) {
        if (raw == null || !raw.trim().matches("^[A-Za-z0-9._-]+/[A-Za-z0-9._-]+$")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Repository must be in owner/repo format");
        }
        return raw.trim();
    }

    private void deleteTempDir(Path dir) {
        if (dir == null) return;
        try (var stream = Files.walk(dir)) {
            stream.sorted(Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (IOException ignored) {}
            });
        } catch (IOException ignored) {}
    }

    public record ImportResult(UUID projectId, String repoFullName, String branch, String commitSha, int importedFiles) {}
    public record PushResult(String repoFullName, String branch, String commitSha, String commitMessage) {}
    public record CreatePrRequest(String title, String headBranch, String baseBranch, String body) {}
}
