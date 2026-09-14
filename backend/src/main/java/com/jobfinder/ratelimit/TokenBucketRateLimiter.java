package com.jobfinder.ratelimit;

import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/**
 * Distributed token bucket (see {@code redis/token_bucket.lua}). Used to keep scrapers polite per domain and to
 * stay under the LLM API quota, both of which are shared by every consumer instance, so an in-process limiter
 * would undercount.
 */
@Component
public class TokenBucketRateLimiter {

    public record Limit(int capacity, double refillPerSecond) {
        public Limit {
            if (capacity < 1 || refillPerSecond <= 0) {
                throw new IllegalArgumentException("capacity must be >= 1 and refillPerSecond > 0");
            }
        }
    }

    /** {@code retryAfter} is zero when acquired, otherwise how long until the request could succeed. */
    public record Result(boolean acquired, Duration retryAfter) {
    }

    private static final RedisScript<Long> SCRIPT =
            RedisScript.of(new ClassPathResource("redis/token_bucket.lua"), Long.class);

    private final StringRedisTemplate redis;

    public TokenBucketRateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public Result tryAcquire(String bucketKey, Limit limit) {
        Long waitMs = redis.execute(SCRIPT, List.of(bucketKey),
                String.valueOf(limit.capacity()), String.valueOf(limit.refillPerSecond()), "1");
        long wait = waitMs == null ? 0 : waitMs;
        return new Result(wait == 0, Duration.ofMillis(wait));
    }

    public static String domainKey(String host) {
        return "rl:domain:" + host.toLowerCase(java.util.Locale.ROOT);
    }
}
