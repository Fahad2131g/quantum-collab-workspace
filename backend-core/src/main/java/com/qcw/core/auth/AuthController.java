package com.qcw.core.auth;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/register")
    public ResponseEntity<AuthService.RegisterResponse> register(
        @RequestBody AuthService.RegisterRequest request,
        HttpServletRequest httpRequest
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(authService.register(request, httpRequest.getRemoteAddr()));
    }

    @PostMapping("/verify-email")
    public ResponseEntity<Map<String, String>> verifyEmail(@RequestParam String token) {
        authService.verifyEmail(token);
        return ResponseEntity.ok(Map.of("message", "Email verified successfully. You can now log in."));
    }

    @PostMapping("/login")
    public ResponseEntity<AuthService.AuthTokenResponse> login(
        @RequestBody AuthService.LoginRequest request,
        HttpServletRequest httpRequest
    ) {
        return ResponseEntity.ok(authService.login(request, httpRequest.getRemoteAddr()));
    }

    @PostMapping("/refresh")
    public ResponseEntity<AuthService.AuthTokenResponse> refresh(@RequestBody RefreshRequest request) {
        return ResponseEntity.ok(authService.refresh(request.refreshToken()));
    }

    @PostMapping("/logout")
    public ResponseEntity<Map<String, String>> logout(@RequestBody RefreshRequest request) {
        authService.logout(request.refreshToken());
        return ResponseEntity.ok(Map.of("message", "Logged out successfully."));
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<Map<String, String>> forgotPassword(
        @RequestBody ForgotPasswordRequest request,
        HttpServletRequest httpRequest
    ) {
        authService.forgotPassword(request.email(), httpRequest.getRemoteAddr());
        // Always return the same generic message to prevent email enumeration attacks
        return ResponseEntity.ok(Map.of(
            "message", "If an account with that email exists, a password reset link/token has been sent."
        ));
    }

    @PostMapping("/reset-password")
    public ResponseEntity<Map<String, String>> resetPassword(
        @RequestBody ResetPasswordRequest request,
        HttpServletRequest httpRequest
    ) {
        authService.resetPassword(request.token(), request.newPassword(), httpRequest.getRemoteAddr());
        return ResponseEntity.ok(Map.of("message", "Password has been reset successfully. You can now log in."));
    }

    @GetMapping("/me")
    public ResponseEntity<AuthService.UserProfileResponse> me(Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(authService.getProfile(userId));
    }

    @PostMapping("/2fa/setup")
    public ResponseEntity<AuthService.TotpSetupResponse> setupTotp(Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(authService.setupTotp(userId));
    }

    @PostMapping("/2fa/enable")
    public ResponseEntity<Map<String, Object>> enableTotp(
        Authentication authentication,
        @RequestBody TotpEnableRequest request
    ) {
        UUID userId = (UUID) authentication.getPrincipal();
        List<String> recoveryCodes = authService.enableTotp(userId, request.code());
        return ResponseEntity.ok(Map.of(
            "message", "TOTP 2FA enabled. Save these recovery codes in a safe place!",
            "recoveryCodes", recoveryCodes
        ));
    }

    public record RefreshRequest(String refreshToken) {}
    public record TotpEnableRequest(String code) {}
    public record ForgotPasswordRequest(String email) {}
    public record ResetPasswordRequest(String token, String newPassword) {}
}
