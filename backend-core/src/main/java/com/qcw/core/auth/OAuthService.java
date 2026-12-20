package com.qcw.core.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.qcw.core.audit.AuditLogService;
import com.qcw.core.security.crypto.SecretEncryptionService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Live GitHub & Google OAuth2 service:
 * - Generates authorize URLs with Redis CSRF state
 * - Exchanges authorization code for real provider access token
 * - Fetches user profile & email from GitHub / Google
 * - Creates or links user in PostgreSQL & stores AES-256-GCM encrypted OAuth token
 * - Issues a real JWT for our workspace
 */
@Service
public class OAuthService {

    private final StringRedisTemplate redisTemplate;
    private final UserRepository userRepository;
    private final UserOAuthAccountRepository oauthAccountRepository;
    private final SecretEncryptionService secretEncryptionService;
    private final JwtService jwtService;
    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpClient httpClient = HttpClient.newHttpClient();

    @Value("${qcw.security.oauth.github.client-id:}")
    private String githubClientId;

    @Value("${qcw.security.oauth.github.client-secret:}")
    private String githubClientSecret;

    @Value("${qcw.security.oauth.google.client-id:}")
    private String googleClientId;

    @Value("${qcw.security.oauth.google.client-secret:}")
    private String googleClientSecret;

    @Value("${qcw.security.oauth.redirect-base:http://localhost:8080/api/v1/auth/oauth}")
    private String redirectBase;

    @Value("${qcw.security.webauthn.origin:http://localhost:3000}")
    private String frontendUrl;

    public OAuthService(
        StringRedisTemplate redisTemplate,
        UserRepository userRepository,
        UserOAuthAccountRepository oauthAccountRepository,
        SecretEncryptionService secretEncryptionService,
        JwtService jwtService,
        AuditLogService auditLogService
    ) {
        this.redisTemplate = redisTemplate;
        this.userRepository = userRepository;
        this.oauthAccountRepository = oauthAccountRepository;
        this.secretEncryptionService = secretEncryptionService;
        this.jwtService = jwtService;
        this.auditLogService = auditLogService;
    }

    public String getFrontendUrl() {
        return frontendUrl;
    }

    public Map<String, Object> buildAuthorizeUrl(String providerRaw) {
        String provider = providerRaw.toLowerCase().trim();
        String state = UUID.randomUUID().toString();
        redisTemplate.opsForValue().set("qcw:oauth:state:" + state, provider, Duration.ofMinutes(10));

        String redirectUri = URLEncoder.encode(redirectBase + "/" + provider + "/callback", StandardCharsets.UTF_8);

        if ("github".equals(provider)) {
            boolean configured = !githubClientId.isBlank() && !githubClientSecret.isBlank();
            String url = "https://github.com/login/oauth/authorize?client_id="
                + URLEncoder.encode(configured ? githubClientId : "NOT_CONFIGURED", StandardCharsets.UTF_8)
                + "&redirect_uri=" + redirectUri
                + "&scope=read:user%20user:email%20repo"
                + "&state=" + state;
            return Map.of("provider", "GITHUB", "configured", configured, "state", state, "authorizeUrl", url);
        }

        if ("google".equals(provider)) {
            boolean configured = !googleClientId.isBlank() && !googleClientSecret.isBlank();
            String url = "https://accounts.google.com/o/oauth2/v2/auth?client_id="
                + URLEncoder.encode(configured ? googleClientId : "NOT_CONFIGURED", StandardCharsets.UTF_8)
                + "&redirect_uri=" + redirectUri
                + "&response_type=code"
                + "&scope=openid%20email%20profile"
                + "&state=" + state;
            return Map.of("provider", "GOOGLE", "configured", configured, "state", state, "authorizeUrl", url);
        }

        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported OAuth provider: " + providerRaw);
    }

    @Transactional
    public OAuthLoginResult handleCallback(String providerRaw, String code, String state) {
        String provider = providerRaw.toLowerCase().trim();
        String storedProvider = redisTemplate.opsForValue().get("qcw:oauth:state:" + state);
        if (storedProvider == null || !storedProvider.equals(provider)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or expired OAuth CSRF state");
        }
        redisTemplate.delete("qcw:oauth:state:" + state);

        if (code == null || code.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Missing OAuth authorization code");
        }

        try {
            OAuthUserProfile profile = "github".equals(provider)
                ? exchangeGitHub(code)
                : "google".equals(provider)
                    ? exchangeGoogle(code)
                    : null;

            if (profile == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported provider: " + providerRaw);
            }

            User user = findOrCreateUser(profile);
            upsertOAuthAccount(user.getId(), profile);

            String jwt = jwtService.generateAccessToken(user);
            auditLogService.recordEvent(
                null,
                user.getId(),
                "OAUTH_LOGIN_" + profile.provider(),
                "USER",
                user.getId().toString(),
                null,
                "{\"provider\":\"" + profile.provider() + "\"}"
            );

            return new OAuthLoginResult(profile.provider(), user.getEmail(), user.getUsername(), jwt);
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "OAuth exchange failed: " + e.getMessage(), e);
        }
    }

    private OAuthUserProfile exchangeGitHub(String code) throws Exception {
        if (githubClientId.isBlank() || githubClientSecret.isBlank()) {
            throw new ResponseStatusException(HttpStatus.PRECONDITION_FAILED, "GitHub OAuth credentials not set in .env");
        }
        String redirectUri = redirectBase + "/github/callback";
        String body = "client_id=" + enc(githubClientId)
            + "&client_secret=" + enc(githubClientSecret)
            + "&code=" + enc(code)
            + "&redirect_uri=" + enc(redirectUri);

        HttpRequest tokenReq = HttpRequest.newBuilder()
            .uri(URI.create("https://github.com/login/oauth/access_token"))
            .header("Accept", "application/json")
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();
        HttpResponse<String> tokenRes = httpClient.send(tokenReq, HttpResponse.BodyHandlers.ofString());
        JsonNode tokenJson = objectMapper.readTree(tokenRes.body());
        String accessToken = tokenJson.path("access_token").asText("");
        if (accessToken.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub token error: " + tokenRes.body());
        }

        HttpRequest userReq = HttpRequest.newBuilder()
            .uri(URI.create("https://api.github.com/user"))
            .header("Authorization", "Bearer " + accessToken)
            .header("Accept", "application/vnd.github+json")
            .GET()
            .build();
        JsonNode userJson = objectMapper.readTree(httpClient.send(userReq, HttpResponse.BodyHandlers.ofString()).body());
        String providerUserId = userJson.path("id").asText();
        String login = userJson.path("login").asText("gh_user");
        String fullName = userJson.path("name").asText(login);
        String email = userJson.path("email").asText("");

        if (email.isBlank() || "null".equals(email)) {
            HttpRequest emailReq = HttpRequest.newBuilder()
                .uri(URI.create("https://api.github.com/user/emails"))
                .header("Authorization", "Bearer " + accessToken)
                .header("Accept", "application/vnd.github+json")
                .GET()
                .build();
            JsonNode emails = objectMapper.readTree(httpClient.send(emailReq, HttpResponse.BodyHandlers.ofString()).body());
            if (emails.isArray()) {
                for (JsonNode e : emails) {
                    if (e.path("primary").asBoolean(false)) {
                        email = e.path("email").asText("");
                        break;
                    }
                }
                if (email.isBlank() && !emails.isEmpty()) {
                    email = emails.get(0).path("email").asText("");
                }
            }
        }
        if (email.isBlank()) {
            email = login + "@users.noreply.github.com";
        }
        return new OAuthUserProfile("GITHUB", providerUserId, email.toLowerCase(), login, fullName, accessToken);
    }

    private OAuthUserProfile exchangeGoogle(String code) throws Exception {
        if (googleClientId.isBlank() || googleClientSecret.isBlank()) {
            throw new ResponseStatusException(HttpStatus.PRECONDITION_FAILED, "Google OAuth credentials not set in .env");
        }
        String redirectUri = redirectBase + "/google/callback";
        String body = "client_id=" + enc(googleClientId)
            + "&client_secret=" + enc(googleClientSecret)
            + "&code=" + enc(code)
            + "&grant_type=authorization_code"
            + "&redirect_uri=" + enc(redirectUri);

        HttpRequest tokenReq = HttpRequest.newBuilder()
            .uri(URI.create("https://oauth2.googleapis.com/token"))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();
        HttpResponse<String> tokenRes = httpClient.send(tokenReq, HttpResponse.BodyHandlers.ofString());
        JsonNode tokenJson = objectMapper.readTree(tokenRes.body());
        String accessToken = tokenJson.path("access_token").asText("");
        if (accessToken.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Google token error: " + tokenRes.body());
        }

        HttpRequest userReq = HttpRequest.newBuilder()
            .uri(URI.create("https://www.googleapis.com/oauth2/v3/userinfo"))
            .header("Authorization", "Bearer " + accessToken)
            .GET()
            .build();
        JsonNode userJson = objectMapper.readTree(httpClient.send(userReq, HttpResponse.BodyHandlers.ofString()).body());
        String providerUserId = userJson.path("sub").asText();
        String email = userJson.path("email").asText("").toLowerCase();
        String fullName = userJson.path("name").asText(email);
        String usernameBase = email.contains("@") ? email.substring(0, email.indexOf('@')) : "google_user";
        return new OAuthUserProfile("GOOGLE", providerUserId, email, usernameBase, fullName, accessToken);
    }

    private User findOrCreateUser(OAuthUserProfile profile) {
        var existingOAuth = oauthAccountRepository.findByProviderAndProviderUserId(
            profile.provider(), profile.providerUserId()
        );
        if (existingOAuth.isPresent()) {
            return userRepository.findById(existingOAuth.get().getUserId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Linked user missing"));
        }

        var existingByEmail = userRepository.findByEmailIgnoreCase(profile.email());
        if (existingByEmail.isPresent()) {
            User u = existingByEmail.get();
            if (!u.isEmailVerified()) {
                u.setEmailVerified(true);
                u.setUpdatedAt(Instant.now());
                userRepository.save(u);
            }
            return u;
        }

        String username = profile.username().replaceAll("[^a-zA-Z0-9._-]", "");
        if (username.isBlank()) username = "user";
        while (userRepository.existsByUsernameIgnoreCase(username)) {
            username = username + "_" + (int) (Math.random() * 9000 + 1000);
        }

        User user = new User();
        user.setEmail(profile.email());
        user.setUsername(username);
        user.setFullName(profile.fullName());
        user.setPasswordHash(null); // OAuth-only account
        user.setEmailVerified(true);
        return userRepository.save(user);
    }

    private void upsertOAuthAccount(UUID userId, OAuthUserProfile profile) {
        UserOAuthAccount account = oauthAccountRepository
            .findByProviderAndProviderUserId(profile.provider(), profile.providerUserId())
            .orElseGet(UserOAuthAccount::new);
        account.setUserId(userId);
        account.setProvider(profile.provider());
        account.setProviderUserId(profile.providerUserId());
        account.setAccessTokenEncrypted(secretEncryptionService.encrypt(profile.accessToken()));
        oauthAccountRepository.save(account);
    }

    private String enc(String val) {
        return URLEncoder.encode(val, StandardCharsets.UTF_8);
    }

    public record OAuthUserProfile(
        String provider,
        String providerUserId,
        String email,
        String username,
        String fullName,
        String accessToken
    ) {}

    public record OAuthLoginResult(
        String provider,
        String email,
        String username,
        String accessToken
    ) {}
}
