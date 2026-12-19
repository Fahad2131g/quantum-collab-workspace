package com.qcw.core.security.guard;

import com.qcw.core.security.crypto.CryptoService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/guard")
public class GuardController {

    private final CryptoService cryptoService;
    private final CaptchaService captchaService;
    private final DeviceEmailCheckService deviceEmailCheckService;
    private final LockoutService lockoutService;

    public GuardController(
        CryptoService cryptoService,
        CaptchaService captchaService,
        DeviceEmailCheckService deviceEmailCheckService,
        LockoutService lockoutService
    ) {
        this.cryptoService = cryptoService;
        this.captchaService = captchaService;
        this.deviceEmailCheckService = deviceEmailCheckService;
        this.lockoutService = lockoutService;
    }

    @GetMapping("/status")
    public ResponseEntity<Map<String, Object>> status() {
        return ResponseEntity.ok(Map.of(
            "pqcEnabled", cryptoService.isPostQuantumEnabled(),
            "keyExchangeAlgorithm", cryptoService.getActiveKeyExchangeAlgorithm(),
            "signatureAlgorithm", cryptoService.getActiveSignatureAlgorithm(),
            "captchaEnabled", captchaService.isEnabled(),
            "captchaProvider", captchaService.getProvider(),
            "status", "ACTIVE"
        ));
    }

    @PostMapping("/check")
    public ResponseEntity<Map<String, Object>> preflightCheck(
        @RequestBody GuardCheckRequest request,
        HttpServletRequest httpRequest
    ) {
        boolean disposableEmail = deviceEmailCheckService.isDisposableEmail(request.email());
        boolean captchaOk = captchaService.verifyToken(request.captchaToken(), httpRequest.getRemoteAddr());
        boolean accountLocked = lockoutService.isLocked(request.email());
        long lockSeconds = accountLocked ? lockoutService.getRemainingLockSeconds(request.email()) : 0L;
        DeviceEmailCheckService.DeviceCheckResult deviceResult =
            deviceEmailCheckService.checkDeviceForSignup(request.deviceFingerprint());

        boolean allowed = !disposableEmail && captchaOk && !accountLocked && deviceResult.allowed();

        return ResponseEntity.ok(Map.of(
            "allowed", allowed,
            "disposableEmail", disposableEmail,
            "captchaVerified", captchaOk,
            "accountLocked", accountLocked,
            "lockRemainingSeconds", lockSeconds,
            "deviceCheck", deviceResult
        ));
    }

    public record GuardCheckRequest(
        String email,
        String deviceFingerprint,
        String captchaToken
    ) {}
}
