package com.qcw.core.security.guard;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

/**
 * Real Cloudflare Turnstile server-side CAPTCHA verification.
 * Set CAPTCHA_ENABLED=true and TURNSTILE_SECRET_KEY in .env for production.
 */
@Service
public class CaptchaService {

    private static final Logger log = LoggerFactory.getLogger(CaptchaService.class);
    private static final String TURNSTILE_VERIFY_URL = "https://challenges.cloudflare.com/turnstile/v0/siteverify";

    private final HttpClient httpClient = HttpClient.newHttpClient();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${qcw.security.captcha.enabled:false}")
    private boolean captchaEnabled;

    @Value("${qcw.security.captcha.provider:turnstile}")
    private String provider;

    @Value("${qcw.security.captcha.secret-key:}")
    private String secretKey;

    public boolean verifyToken(String token, String remoteIp) {
        if (!captchaEnabled) {
            // Local development mode: bypass external CAPTCHA verification
            return true;
        }
        if (token == null || token.isBlank() || secretKey == null || secretKey.isBlank()) {
            return false;
        }
        try {
            String form = "secret=" + enc(secretKey)
                + "&response=" + enc(token)
                + (remoteIp != null && !remoteIp.isBlank() ? "&remoteip=" + enc(remoteIp) : "");

            HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(TURNSTILE_VERIFY_URL))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
            HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            JsonNode json = objectMapper.readTree(res.body());
            return json.path("success").asBoolean(false);
        } catch (Exception e) {
            log.warn("CAPTCHA verification error: {}", e.getMessage());
            return false;
        }
    }

    public boolean isEnabled() {
        return captchaEnabled;
    }

    public String getProvider() {
        return provider;
    }

    private String enc(String v) {
        return URLEncoder.encode(v, StandardCharsets.UTF_8);
    }
}
