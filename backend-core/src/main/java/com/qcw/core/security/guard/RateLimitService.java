package com.qcw.core.security.guard;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;

@Service
public class RateLimitService {

    private final StringRedisTemplate redisTemplate;

    @Value("${qcw.security.rate-limit.max-requests:20}")
    private long maxRequests;

    @Value("${qcw.security.rate-limit.window-seconds:60}")
    private long windowSeconds;

    public RateLimitService(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    public RateLimitResult checkRateLimit(String scope, String key) {
        long limit = "auth".equals(scope) ? maxRequests : Math.max(maxRequests * 6, 120L);
        String redisKey = "qcw:rl:" + scope + ":" + key;
        Long count = redisTemplate.opsForValue().increment(redisKey);
        if (count != null && count == 1L) {
            redisTemplate.expire(redisKey, Duration.ofSeconds(windowSeconds));
        }

        long current = count == null ? 0L : count;
        long remaining = Math.max(0L, limit - current);
        boolean allowed = current <= limit;
        long retryAfter = allowed ? 0L : getTtlSeconds(redisKey);

        return new RateLimitResult(allowed, current, limit, remaining, retryAfter);
    }

    private long getTtlSeconds(String redisKey) {
        Long ttl = redisTemplate.getExpire(redisKey);
        return (ttl == null || ttl < 0) ? windowSeconds : ttl;
    }

    public record RateLimitResult(
        boolean allowed,
        long currentCount,
        long limit,
        long remaining,
        long retryAfterSeconds
    ) {}
}
