package com.qcw.core.security.guard;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;

@Service
public class LockoutService {

    private final StringRedisTemplate redisTemplate;

    @Value("${qcw.security.lockout.max-attempts:5}")
    private long maxAttempts;

    @Value("${qcw.security.lockout.duration-minutes:15}")
    private long lockoutMinutes;

    public LockoutService(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    public boolean isLocked(String identifier) {
        return Boolean.TRUE.equals(redisTemplate.hasKey(lockKey(identifier)));
    }

    public long getRemainingLockSeconds(String identifier) {
        Long ttl = redisTemplate.getExpire(lockKey(identifier));
        return (ttl == null || ttl < 0) ? 0L : ttl;
    }

    public LockoutStatus recordFailedAttempt(String identifier) {
        String attemptsKey = attemptsKey(identifier);
        Long attempts = redisTemplate.opsForValue().increment(attemptsKey);
        if (attempts != null && attempts == 1L) {
            redisTemplate.expire(attemptsKey, Duration.ofMinutes(lockoutMinutes));
        }

        long current = attempts == null ? 0L : attempts;
        if (current >= maxAttempts) {
            redisTemplate.opsForValue().set(lockKey(identifier), "LOCKED", Duration.ofMinutes(lockoutMinutes));
            redisTemplate.delete(attemptsKey);
            return new LockoutStatus(true, current, maxAttempts, lockoutMinutes * 60);
        }

        return new LockoutStatus(false, current, maxAttempts, 0L);
    }

    public void resetAttempts(String identifier) {
        redisTemplate.delete(attemptsKey(identifier));
        redisTemplate.delete(lockKey(identifier));
    }

    private String attemptsKey(String identifier) {
        return "qcw:lockout:attempts:" + identifier.toLowerCase();
    }

    private String lockKey(String identifier) {
        return "qcw:lockout:locked:" + identifier.toLowerCase();
    }

    public record LockoutStatus(
        boolean locked,
        long attempts,
        long maxAttempts,
        long lockSeconds
    ) {}
}
