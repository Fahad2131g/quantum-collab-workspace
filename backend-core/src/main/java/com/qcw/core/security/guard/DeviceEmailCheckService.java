package com.qcw.core.security.guard;

import com.qcw.core.security.crypto.CryptoService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Set;

/**
 * Checks disposable email domains and limits how many accounts/trials
 * can be created from the same device fingerprint (blocks trial abuse).
 */
@Service
public class DeviceEmailCheckService {

    private static final Set<String> DISPOSABLE_DOMAINS = Set.of(
        "mailinator.com",
        "tempmail.com",
        "10minutemail.com",
        "guerrillamail.com",
        "throwawaymail.com",
        "yopmail.com",
        "trashmail.com"
    );

    private final StringRedisTemplate redisTemplate;
    private final CryptoService cryptoService;

    @Value("${qcw.security.trial-guard.max-accounts-per-device:2}")
    private long maxAccountsPerDevice;

    @Value("${qcw.security.trial-guard.window-days:30}")
    private long windowDays;

    public DeviceEmailCheckService(StringRedisTemplate redisTemplate, CryptoService cryptoService) {
        this.redisTemplate = redisTemplate;
        this.cryptoService = cryptoService;
    }

    public boolean isDisposableEmail(String email) {
        if (email == null || !email.contains("@")) {
            return true;
        }
        String domain = email.substring(email.indexOf('@') + 1).toLowerCase().trim();
        return DISPOSABLE_DOMAINS.contains(domain);
    }

    public DeviceCheckResult checkDeviceForSignup(String deviceFingerprint) {
        if (deviceFingerprint == null || deviceFingerprint.isBlank()) {
            return new DeviceCheckResult(false, 0, maxAccountsPerDevice, "Missing device fingerprint");
        }
        String hashedDevice = cryptoService.sha256Hex(deviceFingerprint.trim());
        String key = "qcw:device:signups:" + hashedDevice;
        String value = redisTemplate.opsForValue().get(key);
        long count = value == null ? 0L : Long.parseLong(value);

        if (count >= maxAccountsPerDevice) {
            return new DeviceCheckResult(
                false,
                count,
                maxAccountsPerDevice,
                "Maximum free/trial accounts reached for this device"
            );
        }
        return new DeviceCheckResult(true, count, maxAccountsPerDevice, "OK");
    }

    public void recordDeviceSignup(String deviceFingerprint) {
        if (deviceFingerprint == null || deviceFingerprint.isBlank()) {
            return;
        }
        String hashedDevice = cryptoService.sha256Hex(deviceFingerprint.trim());
        String key = "qcw:device:signups:" + hashedDevice;
        Long count = redisTemplate.opsForValue().increment(key);
        if (count != null && count == 1L) {
            redisTemplate.expire(key, Duration.ofDays(windowDays));
        }
    }

    public record DeviceCheckResult(
        boolean allowed,
        long currentSignups,
        long maxAllowed,
        String reason
    ) {}
}
