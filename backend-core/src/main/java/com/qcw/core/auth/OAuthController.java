package com.qcw.core.auth;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/auth/oauth")
public class OAuthController {

    private final OAuthService oAuthService;

    public OAuthController(OAuthService oAuthService) {
        this.oAuthService = oAuthService;
    }

    @GetMapping("/{provider}/authorize")
    public ResponseEntity<Map<String, Object>> authorize(@PathVariable String provider) {
        return ResponseEntity.ok(oAuthService.buildAuthorizeUrl(provider));
    }

    @GetMapping("/{provider}/callback")
    public void callback(
        @PathVariable String provider,
        @RequestParam(required = false) String code,
        @RequestParam String state,
        HttpServletResponse response
    ) throws IOException {
        OAuthService.OAuthLoginResult result = oAuthService.handleCallback(provider, code, state);
        String redirect = oAuthService.getFrontendUrl()
            + "/?oauthToken=" + URLEncoder.encode(result.accessToken(), StandardCharsets.UTF_8)
            + "&provider=" + URLEncoder.encode(result.provider(), StandardCharsets.UTF_8);
        response.sendRedirect(redirect);
    }
}
