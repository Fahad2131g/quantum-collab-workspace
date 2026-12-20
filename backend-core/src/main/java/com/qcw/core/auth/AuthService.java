package com.qcw.core.auth;

import com.qcw.core.audit.AuditLogService;
import com.qcw.core.rbac.DeviceSessionService;
import com.qcw.core.security.crypto.CryptoService;
import com.qcw.core.security.crypto.SecretEncryptionService;
import com.qcw.core.security.guard.CaptchaService;
import com.qcw.core.security.guard.DeviceEmailCheckService;
import com.qcw.core.security.guard.LockoutService;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final UserRecoveryCodeRepository recoveryCodeRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final EmailService emailService;
    private final TotpService totpService;
    private final CryptoService cryptoService;
    private final SecretEncryptionService secretEncryptionService;
    private final AuditLogService auditLogService;
    private final DeviceSessionService deviceSessionService;
    private final CaptchaService captchaService;
    private final LockoutService lockoutService;
    private final DeviceEmailCheckService deviceEmailCheckService;
    private final StringRedisTemplate redisTemplate;

    public AuthService(
        UserRepository userRepository,
        RefreshTokenRepository refreshTokenRepository,
        UserRecoveryCodeRepository recoveryCodeRepository,
        PasswordEncoder passwordEncoder,
        JwtService jwtService,
        EmailService emailService,
        TotpService totpService,
        CryptoService cryptoService,
        SecretEncryptionService secretEncryptionService,
        AuditLogService auditLogService,
        DeviceSessionService deviceSessionService,
        CaptchaService captchaService,
        LockoutService lockoutService,
        DeviceEmailCheckService deviceEmailCheckService,
        StringRedisTemplate redisTemplate
    ) {
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.recoveryCodeRepository = recoveryCodeRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.emailService = emailService;
        this.totpService = totpService;
        this.cryptoService = cryptoService;
        this.secretEncryptionService = secretEncryptionService;
        this.auditLogService = auditLogService;
        this.deviceSessionService = deviceSessionService;
        this.captchaService = captchaService;
        this.lockoutService = lockoutService;
        this.deviceEmailCheckService = deviceEmailCheckService;
        this.redisTemplate = redisTemplate;
    }

    @Transactional
    public RegisterResponse register(RegisterRequest req, String remoteIp) {
        if (!captchaService.verifyToken(req.captchaToken(), remoteIp)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "CAPTCHA verification failed");
        }
        if (deviceEmailCheckService.isDisposableEmail(req.email())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Disposable email domains are not allowed");
        }
        if (req.deviceFingerprint() != null && !req.deviceFingerprint().isBlank()) {
            var deviceCheck = deviceEmailCheckService.checkDeviceForSignup(req.deviceFingerprint());
            if (!deviceCheck.allowed()) {
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, deviceCheck.reason());
            }
        }
        if (userRepository.existsByEmailIgnoreCase(req.email())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email is already registered");
        }
        if (userRepository.existsByUsernameIgnoreCase(req.username())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Username is already taken");
        }

        User user = new User();
        user.setEmail(req.email().toLowerCase().trim());
        user.setUsername(req.username().trim());
        user.setFullName(req.fullName().trim());
        user.setPasswordHash(passwordEncoder.encode(req.password()));
        user.setEmailVerified(false);
        user = userRepository.save(user);

        if (req.deviceFingerprint() != null && !req.deviceFingerprint().isBlank()) {
            deviceEmailCheckService.recordDeviceSignup(req.deviceFingerprint());
        }

        String verifyToken = UUID.randomUUID().toString();
        redisTemplate.opsForValue().set(
            "qcw:verify-email:" + verifyToken,
            user.getId().toString(),
            Duration.ofHours(24)
        );
        emailService.sendVerificationEmail(user.getEmail(), user.getFullName(), verifyToken);
        auditLogService.recordEvent(null, user.getId(), "USER_REGISTERED", "USER", user.getId().toString(), remoteIp, "{}");

        return new RegisterResponse(
            user.getId(),
            user.getEmail(),
            user.getUsername(),
            "Registration successful. Check Mailpit (http://localhost:8025) to verify your email."
        );
    }

    @Transactional
    public void verifyEmail(String token) {
        String key = "qcw:verify-email:" + token;
        String userIdStr = redisTemplate.opsForValue().get(key);
        if (userIdStr == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid or expired verification token");
        }
        User user = userRepository.findById(UUID.fromString(userIdStr))
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
        user.setEmailVerified(true);
        user.setUpdatedAt(Instant.now());
        userRepository.save(user);
        redisTemplate.delete(key);
        auditLogService.recordEvent(null, user.getId(), "EMAIL_VERIFIED", "USER", user.getId().toString(), null, "{}");
    }

    @Transactional
    public AuthTokenResponse login(LoginRequest req, String remoteIp) {
        String email = req.email().toLowerCase().trim();
        if (!captchaService.verifyToken(req.captchaToken(), remoteIp)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "CAPTCHA verification failed");
        }
        if (lockoutService.isLocked(email)) {
            long seconds = lockoutService.getRemainingLockSeconds(email);
            throw new ResponseStatusException(
                HttpStatus.LOCKED,
                "Account temporarily locked due to failed attempts. Retry in " + seconds + " seconds."
            );
        }

        User user = userRepository.findByEmailIgnoreCase(email).orElse(null);
        if (user == null || user.getPasswordHash() == null
            || !passwordEncoder.matches(req.password(), user.getPasswordHash())) {
            var status = lockoutService.recordFailedAttempt(email);
            if (status.locked()) {
                throw new ResponseStatusException(
                    HttpStatus.LOCKED,
                    "Too many failed attempts. Account locked for " + (status.lockSeconds() / 60) + " minutes."
                );
            }
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid email or password");
        }

        if (!user.isEmailVerified()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Please verify your email before logging in");
        }

        if (user.isTotpEnabled()) {
            boolean mfaOk = verifyTotpOrRecovery(user, req.totpCode());
            if (!mfaOk) {
                throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "MFA_REQUIRED: Valid 6-digit TOTP or recovery code required"
                );
            }
        }

        lockoutService.resetAttempts(email);
        String fp = (req.deviceFingerprint() != null && !req.deviceFingerprint().isBlank())
            ? req.deviceFingerprint()
            : (remoteIp + "|default-device");
        deviceSessionService.recordDeviceLogin(user.getId(), fp, "web", remoteIp);
        auditLogService.recordEvent(null, user.getId(), "LOGIN_SUCCESS", "USER", user.getId().toString(), remoteIp, "{}");
        return issueTokenPair(user, UUID.randomUUID());
    }

    @Transactional
    public AuthTokenResponse refresh(String rawRefreshToken) {
        String hash = cryptoService.sha256Hex(rawRefreshToken);
        RefreshToken existing = refreshTokenRepository.findByTokenHash(hash)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid refresh token"));

        if (existing.isRevoked()) {
            // Token reuse detected! Revoke the entire token family immediately.
            refreshTokenRepository.revokeFamily(existing.getFamilyId());
            auditLogService.recordEvent(null, existing.getUserId(), "REFRESH_TOKEN_REUSE_DETECTED", "SESSION", existing.getFamilyId().toString(), null, "{}");
            throw new ResponseStatusException(
                HttpStatus.UNAUTHORIZED,
                "Refresh token reuse detected. Session family revoked."
            );
        }
        if (existing.getExpiresAt().isBefore(Instant.now())) {
            existing.setRevoked(true);
            refreshTokenRepository.save(existing);
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Refresh token expired");
        }

        existing.setRevoked(true);
        refreshTokenRepository.save(existing);
        redisTemplate.delete("qcw:rt:" + hash);

        User user = userRepository.findById(existing.getUserId())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not found"));

        return issueTokenPair(user, existing.getFamilyId());
    }

    @Transactional
    public void logout(String rawRefreshToken) {
        String hash = cryptoService.sha256Hex(rawRefreshToken);
        refreshTokenRepository.findByTokenHash(hash).ifPresent(rt -> {
            rt.setRevoked(true);
            refreshTokenRepository.save(rt);
            redisTemplate.delete("qcw:rt:" + hash);
        });
    }

    public void forgotPassword(String emailRaw, String remoteIp) {
        if (emailRaw == null || emailRaw.isBlank()) {
            return;
        }
        String email = emailRaw.toLowerCase().trim();
        userRepository.findByEmailIgnoreCase(email).ifPresent(user -> {
            String resetToken = UUID.randomUUID().toString();
            String tokenHash = cryptoService.sha256Hex(resetToken);
            redisTemplate.opsForValue().set(
                "qcw:pwd-reset:" + tokenHash,
                user.getId().toString(),
                Duration.ofMinutes(30)
            );
            emailService.sendPasswordResetEmail(user.getEmail(), user.getFullName(), resetToken);
            auditLogService.recordEvent(null, user.getId(), "PASSWORD_RESET_REQUESTED", "USER", user.getId().toString(), remoteIp, "{}");
        });
    }

    @Transactional
    public void resetPassword(String rawToken, String newPassword, String remoteIp) {
        if (rawToken == null || rawToken.isBlank() || newPassword == null || newPassword.length() < 8) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Valid reset token and password (min 8 chars) required");
        }
        String key = "qcw:pwd-reset:" + cryptoService.sha256Hex(rawToken.trim());
        String userIdStr = redisTemplate.opsForValue().get(key);
        if (userIdStr == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid or expired password reset token");
        }
        redisTemplate.delete(key); // Single-use token

        User user = userRepository.findById(UUID.fromString(userIdStr))
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.setUpdatedAt(Instant.now());
        userRepository.save(user);

        lockoutService.resetAttempts(user.getEmail());
        auditLogService.recordEvent(null, user.getId(), "PASSWORD_RESET_COMPLETED", "USER", user.getId().toString(), remoteIp, "{}");
    }

    @Transactional
    public TotpSetupResponse setupTotp(UUID userId) {
        User user = userRepository.findById(userId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
        String secret = totpService.generateSecret();
        user.setTotpSecretEncrypted(secretEncryptionService.encrypt(secret));
        user.setUpdatedAt(Instant.now());
        userRepository.save(user);
        String otpAuthUri = totpService.buildOtpAuthUri(user.getEmail(), secret);
        return new TotpSetupResponse(secret, otpAuthUri);
    }

    @Transactional
    public List<String> enableTotp(UUID userId, String code) {
        User user = userRepository.findById(userId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
        if (user.getTotpSecretEncrypted() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Call /2fa/setup first");
        }
        if (!totpService.verifyCode(secretEncryptionService.decrypt(user.getTotpSecretEncrypted()), code)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid 6-digit TOTP code");
        }

        user.setTotpEnabled(true);
        user.setUpdatedAt(Instant.now());
        userRepository.save(user);
        auditLogService.recordEvent(null, user.getId(), "TOTP_2FA_ENABLED", "USER", user.getId().toString(), null, "{}");

        recoveryCodeRepository.deleteByUserId(userId);
        List<String> plainCodes = totpService.generateRecoveryCodes(8);
        for (String plain : plainCodes) {
            UserRecoveryCode rc = new UserRecoveryCode();
            rc.setUserId(userId);
            rc.setCodeHash(passwordEncoder.encode(plain));
            recoveryCodeRepository.save(rc);
        }
        return plainCodes;
    }

    public UserProfileResponse getProfile(UUID userId) {
        User user = userRepository.findById(userId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
        return new UserProfileResponse(
            user.getId(),
            user.getEmail(),
            user.getUsername(),
            user.getFullName(),
            user.isEmailVerified(),
            user.isTotpEnabled(),
            user.getTrustScore()
        );
    }

    private boolean verifyTotpOrRecovery(User user, String code) {
        if (code == null || code.isBlank()) {
            return false;
        }
        String trimmed = code.trim();
        if (totpService.verifyCode(secretEncryptionService.decrypt(user.getTotpSecretEncrypted()), trimmed)) {
            return true;
        }
        List<UserRecoveryCode> unused = recoveryCodeRepository.findByUserIdAndUsedFalse(user.getId());
        for (UserRecoveryCode rc : unused) {
            if (passwordEncoder.matches(trimmed, rc.getCodeHash())) {
                rc.setUsed(true);
                rc.setUsedAt(Instant.now());
                recoveryCodeRepository.save(rc);
                return true;
            }
        }
        return false;
    }

    private AuthTokenResponse issueTokenPair(User user, UUID familyId) {
        String accessToken = jwtService.generateAccessToken(user);
        String rawRefresh = jwtService.generateRefreshToken();
        String refreshHash = cryptoService.sha256Hex(rawRefresh);
        long refreshMs = jwtService.getRefreshExpirationMs();

        RefreshToken entity = new RefreshToken();
        entity.setUserId(user.getId());
        entity.setTokenHash(refreshHash);
        entity.setFamilyId(familyId);
        entity.setExpiresAt(Instant.now().plusMillis(refreshMs));
        refreshTokenRepository.save(entity);

        redisTemplate.opsForValue().set(
            "qcw:rt:" + refreshHash,
            user.getId().toString(),
            Duration.ofMillis(refreshMs)
        );

        return new AuthTokenResponse(
            accessToken,
            rawRefresh,
            "Bearer",
            jwtService.getAccessExpirationSeconds()
        );
    }

    public record RegisterRequest(
        String email,
        String username,
        String fullName,
        String password,
        String deviceFingerprint,
        String captchaToken
    ) {}

    public record RegisterResponse(UUID userId, String email, String username, String message) {}

    public record LoginRequest(
        String email,
        String password,
        String totpCode,
        String captchaToken,
        String deviceFingerprint
    ) {}

    public record AuthTokenResponse(
        String accessToken,
        String refreshToken,
        String tokenType,
        long expiresInSeconds
    ) {}

    public record TotpSetupResponse(String secret, String otpAuthUri) {}

    public record UserProfileResponse(
        UUID id,
        String email,
        String username,
        String fullName,
        boolean emailVerified,
        boolean totpEnabled,
        int trustScore
    ) {}
}
