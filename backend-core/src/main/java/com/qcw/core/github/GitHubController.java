package com.qcw.core.github;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.qcw.core.auth.UserOAuthAccount;
import com.qcw.core.auth.UserOAuthAccountRepository;
import com.qcw.core.security.crypto.SecretEncryptionService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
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
    private final HttpClient httpClient = HttpClient.newHttpClient();
    private final ObjectMapper objectMapper = new ObjectMapper();

    public GitHubController(
        UserOAuthAccountRepository oauthAccountRepository,
        SecretEncryptionService secretEncryptionService
    ) {
        this.oauthAccountRepository = oauthAccountRepository;
        this.secretEncryptionService = secretEncryptionService;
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
}
