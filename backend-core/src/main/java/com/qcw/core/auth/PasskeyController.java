package com.qcw.core.auth;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/auth/passkeys")
public class PasskeyController {

    private final PasskeyService passkeyService;

    public PasskeyController(PasskeyService passkeyService) {
        this.passkeyService = passkeyService;
    }

    @PostMapping("/register/options")
    public ResponseEntity<Map<String, Object>> registerOptions(Authentication auth) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.ok(passkeyService.createRegistrationOptions(userId));
    }

    @PostMapping("/register/finish")
    public ResponseEntity<UserPasskey> registerFinish(
        Authentication auth,
        @RequestBody PasskeyService.RegisterPasskeyRequest request
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(passkeyService.finishRegistration(userId, request));
    }

    @PostMapping("/login/options")
    public ResponseEntity<Map<String, Object>> loginOptions(@RequestParam String email) {
        return ResponseEntity.ok(passkeyService.createLoginOptions(email));
    }

    @PostMapping("/login/finish")
    public ResponseEntity<Map<String, Object>> loginFinish(
        @RequestBody PasskeyService.LoginPasskeyRequest request
    ) {
        return ResponseEntity.ok(passkeyService.finishLogin(request));
    }

    @GetMapping
    public ResponseEntity<List<UserPasskey>> listPasskeys(Authentication auth) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.ok(passkeyService.listPasskeys(userId));
    }

    @DeleteMapping("/{passkeyId}")
    public ResponseEntity<Map<String, String>> deletePasskey(
        Authentication auth,
        @PathVariable UUID passkeyId
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        passkeyService.deletePasskey(userId, passkeyId);
        return ResponseEntity.ok(Map.of("message", "Passkey removed"));
    }
}
