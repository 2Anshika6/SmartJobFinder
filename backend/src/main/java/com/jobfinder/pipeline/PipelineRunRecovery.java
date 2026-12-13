package com.jobfinder.pipeline;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

@Component
@RequiredArgsConstructor
public class PipelineRunRecovery {
    public static final Duration LEASE_TTL = Duration.ofHours(2);
    private static final RedisScript<Long> RENEW = RedisScript.of(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('PEXPIRE', KEYS[1], ARGV[2]) end return 0",
            Long.class);

    private final PipelineRunRepository runs;
    private final StringRedisTemplate redis;

    public void heartbeat(PipelineRun run, String lockKey, String token) {
        if (token != null && !Long.valueOf(1).equals(redis.execute(RENEW, List.of(lockKey), token,
                Long.toString(LEASE_TTL.toMillis())))) {
            throw new IllegalStateException("Worker lease expired");
        }
        run.setHeartbeatAt(Instant.now());
        runs.save(run);
    }

    @Scheduled(fixedDelayString = "${jobfit.pipeline.recovery-delay-ms:60000}")
    @Transactional
    public void failAbandoned() {
        Instant now = Instant.now();
        runs.failAbandoned(PipelineRunStatus.RUNNING, PipelineRunStatus.FAILED, now, now.minus(LEASE_TTL));
    }
}
