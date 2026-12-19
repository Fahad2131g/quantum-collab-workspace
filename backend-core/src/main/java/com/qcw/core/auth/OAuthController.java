package com.qcw.core.auth;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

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
    public ResponseEntity<Map<String, Object>> callback(
        @PathVariable String provider,
        @RequestParam(required = false) String code,
        @RequestParam String state
    ) {
        return ResponseEntity.ok(oAuthService.verifyStateAndPrepareCallback(provider, code, state));
    }
}
