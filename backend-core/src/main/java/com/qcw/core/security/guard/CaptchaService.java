package com.qcw.core.security.guard;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class CaptchaService {

    @Value("${qcw.security.captcha.enabled:false}")
    private boolean captchaEnabled;

    @Value("${qcw.security.captcha.provider:turnstile}")
    private String provider;

    public boolean verifyToken(String token, String remoteIp) {
        if (!captchaEnabled) {
            // Local development mode: bypass external CAPTCHA verification
            return true;
        }
        if (token == null || token.isBlank()) {
            return false;
        }
        // Production hook: verify `token` against Cloudflare Turnstile / Google reCAPTCHA API
        return token.length() >= 10;
    }

    public boolean isEnabled() {
        return captchaEnabled;
    }

    public String getProvider() {
        return provider;
    }
}
