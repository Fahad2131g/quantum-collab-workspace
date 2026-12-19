package com.qcw.core.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

/**
 * GitHub & Google OAuth2 authorization URL & CSRF state manager.
 * Set GITHUB_CLIENT_ID / GITHUB_CLIENT_SECRET and GOOGLE_CLIENT_ID / GOOGLE_CLIENT_SECRET
 * in .env to enable live OAuth login redirects.
 */
@Service
public class OAuthService {

    private final StringRedisTemplate redisTemplate;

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

    public OAuthService(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    public Map<String, Object> buildAuthorizeUrl(String providerRaw) {
        String provider = providerRaw.toLowerCase().trim();
        String state = UUID.randomUUID().toString();
        redisTemplate.opsForValue().set("qcw:oauth:state:" + state, provider, Duration.ofMinutes(10));

        String redirectUri = URLEncoder.encode(redirectBase + "/" + provider + "/callback", StandardCharsets.UTF_8);

        if ("github".equals(provider)) {
            boolean configured = !githubClientId.isBlank() && !githubClientSecret.isBlank();
            String url = "https://github.com/login/oauth/authorize?client_id="
                + URLEncoder.encode(githubClientId.isBlank() ? "NOT_CONFIGURED" : githubClientId, StandardCharsets.UTF_8)
                + "&redirect_uri=" + redirectUri
                + "&scope=read:user%20user:email"
                + "&state=" + state;
            return Map.of("provider", "GITHUB", "configured", configured, "state", state, "authorizeUrl", url);
        }

        if ("google".equals(provider)) {
            boolean configured = !googleClientId.isBlank() && !googleClientSecret.isBlank();
            String url = "https://accounts.google.com/o/oauth2/v2/auth?client_id="
                + URLEncoder.encode(googleClientId.isBlank() ? "NOT_CONFIGURED" : googleClientId, StandardCharsets.UTF_8)
                + "&redirect_uri=" + redirectUri
                + "&response_type=code"
                + "&scope=openid%20email%20profile"
                + "&state=" + state;
            return Map.of("provider", "GOOGLE", "configured", configured, "state", state, "authorizeUrl", url);
        }

        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported OAuth provider: " + providerRaw);
    }

    public Map<String, Object> verifyStateAndPrepareCallback(String providerRaw, String code, String state) {
        String provider = providerRaw.toLowerCase().trim();
        String storedProvider = redisTemplate.opsForValue().get("qcw:oauth:state:" + state);
        if (storedProvider == null || !storedProvider.equals(provider)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or expired OAuth CSRF state");
        }
        redisTemplate.delete("qcw:oauth:state:" + state);

        boolean configured = "github".equals(provider)
            ? (!githubClientId.isBlank() && !githubClientSecret.isBlank())
            : (!googleClientId.isBlank() && !googleClientSecret.isBlank());

        if (!configured) {
            return Map.of(
                "provider", provider.toUpperCase(),
                "status", "CREDENTIALS_REQUIRED",
                "message", "Add " + provider.toUpperCase() + "_CLIENT_ID and "
                    + provider.toUpperCase() + "_CLIENT_SECRET to .env to complete live token exchange."
            );
        }

        return Map.of(
            "provider", provider.toUpperCase(),
            "status", "CODE_RECEIVED",
            "codePresent", code != null && !code.isBlank()
        );
    }
}
