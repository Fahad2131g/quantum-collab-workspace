package com.qcw.core.github;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.qcw.core.auth.UserOAuthAccount;
import com.qcw.core.auth.UserOAuthAccountRepository;
import com.qcw.core.security.crypto.SecretEncryptionService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/github")
public class GitHubController {

    private final UserOAuthAccountRepository oauthAccountRepository;
    private final SecretEncryptionService secretEncryptionService;
    private final GitHubSyncService gitHubSyncService;
    private final HttpClient httpClient = HttpClient.newHttpClient();
    private final ObjectMapper objectMapper = new ObjectMapper();

    public GitHubController(
        UserOAuthAccountRepository oauthAccountRepository,
        SecretEncryptionService secretEncryptionService,
        GitHubSyncService gitHubSyncService
    ) {
        this.oauthAccountRepository = oauthAccountRepository;
        this.secretEncryptionService = secretEncryptionService;
        this.gitHubSyncService = gitHubSyncService;
    }

    @GetMapping("/repos")
    public ResponseEntity<List<Map<String, Object>>> listMyRepos(Authentication auth) {
        UUID userId = (UUID) auth.getPrincipal();
        UserOAuthAccount account = oauthAccountRepository.findByUserIdAndProvider(userId, "GITHUB")
            .orElseThrow(() -> new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "GitHub account is not linked. Sign in with GitHub first."
            ));

        String accessToken = secretEncryptionService.decrypt(account.getAccessTokenEncrypted());
        try {
            HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("https://api.github.com/user/repos?per_page=30&sort=updated"))
                .header("Authorization", "Bearer " + accessToken)
                .header("Accept", "application/vnd.github+json")
                .GET()
                .build();
            HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() == 401) {
                throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "GitHub token expired or revoked. Please Sign Out and click 'Continue with GitHub' to reconnect."
                );
            }
            if (res.statusCode() >= 400) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub API error: " + res.body());
            }

            JsonNode root = objectMapper.readTree(res.body());
            List<Map<String, Object>> repos = new ArrayList<>();
            if (root.isArray()) {
                for (JsonNode r : root) {
                    repos.add(Map.of(
                        "id", r.path("id").asLong(),
                        "name", r.path("name").asText(),
                        "fullName", r.path("full_name").asText(),
                        "private", r.path("private").asBoolean(),
                        "url", r.path("html_url").asText(),
                        "defaultBranch", r.path("default_branch").asText("main"),
                        "language", r.path("language").asText("")
                    ));
                }
            }
            return ResponseEntity.ok(repos);
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Failed to fetch GitHub repos: " + e.getMessage(), e);
        }
    }

    @GetMapping("/projects/{projectId}/link")
    public ResponseEntity<ProjectGitHubLink> getProjectLink(
        Authentication auth,
        @PathVariable UUID projectId
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.ok(gitHubSyncService.getLink(projectId, userId));
    }

    @PostMapping("/projects/{projectId}/import")
    public ResponseEntity<GitHubSyncService.ImportResult> importRepo(
        Authentication auth,
        @PathVariable UUID projectId,
        @RequestBody ImportRepoRequest request
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.ok(gitHubSyncService.importRepo(projectId, userId, request.repoFullName(), request.branch()));
    }

    @PostMapping("/projects/{projectId}/push")
    public ResponseEntity<GitHubSyncService.PushResult> pushWorkspace(
        Authentication auth,
        @PathVariable UUID projectId,
        @RequestBody PushRequest request
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.ok(gitHubSyncService.commitAndPush(projectId, userId, request.commitMessage(), request.branch()));
    }

    @PostMapping("/projects/{projectId}/pr")
    public ResponseEntity<Map<String, Object>> createPr(
        Authentication auth,
        @PathVariable UUID projectId,
        @RequestBody GitHubSyncService.CreatePrRequest request
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.ok(gitHubSyncService.createPullRequest(projectId, userId, request));
    }

    @PostMapping("/webhook")
    public ResponseEntity<Map<String, Object>> webhook(
        @RequestHeader(value = "X-GitHub-Event", required = false) String eventType,
        @RequestHeader(value = "X-Hub-Signature-256", required = false) String signature,
        @RequestBody String rawPayload
    ) {
        return ResponseEntity.ok(gitHubSyncService.processWebhook(eventType, signature, rawPayload));
    }

    public record ImportRepoRequest(String repoFullName, String branch) {}
    public record PushRequest(String commitMessage, String branch) {}
}
