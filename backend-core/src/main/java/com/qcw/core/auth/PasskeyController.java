package com.qcw.core.auth;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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

    @PostMapping(value = "/register/options", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> registerOptions(Authentication auth) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.ok(passkeyService.startRegistration(userId));
    }

    @PostMapping("/register/finish")
    public ResponseEntity<UserPasskey> registerFinish(
        Authentication auth,
        @RequestBody FinishRegisterRequest request
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(passkeyService.finishRegistration(userId, request.credentialJson(), request.deviceName()));
    }

    @PostMapping(value = "/login/options", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> loginOptions(@RequestParam String email) {
        return ResponseEntity.ok(passkeyService.startLogin(email));
    }

    @PostMapping("/login/finish")
    public ResponseEntity<Map<String, Object>> loginFinish(@RequestBody FinishLoginRequest request) {
        return ResponseEntity.ok(passkeyService.finishLogin(request.email(), request.credentialJson()));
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

    public record FinishRegisterRequest(String credentialJson, String deviceName) {}
    public record FinishLoginRequest(String email, String credentialJson) {}
}
