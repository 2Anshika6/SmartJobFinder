package com.jobfinder.scrape;

import com.jobfinder.company.CareerSource;
import com.jobfinder.company.CareerSourceRepository;
import com.jobfinder.company.ReviewStatus;
import com.jobfinder.company.ScrapeStrategy;
import com.jobfinder.config.CacheConfig;
import com.jobfinder.events.Topics;
import com.jobfinder.job.pipeline.JobDiscovered;
import com.jobfinder.outbox.OutboxWriter;
import com.jobfinder.pipeline.PipelineRun;
import com.jobfinder.pipeline.PipelineRunRepository;
import com.jobfinder.pipeline.PipelineRunRecovery;
import com.jobfinder.pipeline.PipelineRunStatus;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.cache.CacheManager;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.core.task.TaskExecutor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Runs every APPROVED, non-MANUAL career source through its vendor adapter and publishes what it finds to
 * {@code jobs.discovered}. One run at a time (Redis lock, same shape as {@link com.jobfinder.portal.PortalResolutionService}),
 * each company's fetch-then-store on its own so a crash mid-run keeps whatever already landed.
 */
@Slf4j
@Service
public class JobScrapeService {

    public static final String RUN_KIND = "SCRAPE";
    static final String LOCK_KEY = "lock:job-scrape";

    private static final RedisScript<Long> RELEASE = RedisScript.of(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) else return 0 end",
            Long.class);

    public static class AlreadyRunningException extends RuntimeException {
        AlreadyRunningException() {
            super("A scrape run is already in progress");
        }
    }

    private final Map<com.jobfinder.company.AtsVendor, JobSourceAdapter> adapters;
    private final CareerSourceRepository sources;
    private final PipelineRunRepository runs;
    private final TransactionTemplate tx;
    private final StringRedisTemplate redis;
    private final OutboxWriter outbox;
    private final TaskExecutor executor;
    private final CircuitBreakerRegistry circuitBreakers;
    private final JdbcClient jdbc;
    private final CacheManager cacheManager;
    private final PipelineRunRecovery recovery;

    public JobScrapeService(List<JobSourceAdapter> adapterList, CareerSourceRepository sources,
                            PipelineRunRepository runs, TransactionTemplate tx, StringRedisTemplate redis,
                            OutboxWriter outbox, @Qualifier("applicationTaskExecutor") TaskExecutor executor,
                            CircuitBreakerRegistry circuitBreakers, JdbcClient jdbc, CacheManager cacheManager,
                            PipelineRunRecovery recovery) {
        this.adapters = adapterList.stream().collect(Collectors.toMap(JobSourceAdapter::vendor, Function.identity()));
        this.sources = sources;
        this.runs = runs;
        this.tx = tx;
        this.redis = redis;
        this.outbox = outbox;
        this.executor = executor;
        this.circuitBreakers = circuitBreakers;
        this.jdbc = jdbc;
        this.cacheManager = cacheManager;
        this.recovery = recovery;
    }

    public long start() {
        String lockToken = UUID.randomUUID().toString();
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(LOCK_KEY, lockToken, PipelineRunRecovery.LEASE_TTL))) {
            throw new AlreadyRunningException();
        }
        PipelineRun run;
        try {
            run = new PipelineRun();
            run.setKind(RUN_KIND);
            run = runs.save(run);
        } catch (RuntimeException e) {
            release(lockToken);
            throw e;
        }
        long runId = run.getId();
        try {
            executor.execute(() -> {
                try {
                    scrapeAll(runId, lockToken);
                } finally {
                    release(lockToken);
                }
            });
        } catch (RuntimeException e) {
            release(lockToken);
            finish(run, PipelineRunStatus.FAILED, "Scrape worker could not be started");
            throw e;
        }
        return runId;
    }

    /** Synchronous body of a run. Package-visible for tests. */
    void scrapeAll(long runId) {
        scrapeAll(runId, null);
    }

    private void scrapeAll(long runId, String lockToken) {
        MDC.put(Topics.MDC_RUN_ID, String.valueOf(runId));
        try {
            doScrapeAll(runId, lockToken);
        } finally {
            MDC.remove(Topics.MDC_RUN_ID);
        }
    }

    private void doScrapeAll(long runId, String lockToken) {
        PipelineRun run = runs.findById(runId).orElseThrow();
        Map<String, Object> stats = new LinkedHashMap<>();
        int processed = 0, ok = 0, failed = 0, skippedNoAdapter = 0, jobsFound = 0;
        try {
            List<CareerSource> approved = sources.findByReviewStatusAndScrapeStrategyNot(
                    ReviewStatus.APPROVED, ScrapeStrategy.MANUAL);
            stats.put("sources", approved.size());

            for (CareerSource source : approved) {
                recovery.heartbeat(run, LOCK_KEY, lockToken);
                JobSourceAdapter adapter = adapters.get(source.getAtsVendor());
                if (adapter == null) {
                    skippedNoAdapter++;
                    processed++;
                    continue;
                }
                try {
                    // One circuit breaker per vendor (not per source): if Greenhouse itself is down, every
                    // Greenhouse-backed company in this run should fail fast instead of each waiting out its own
                    // timeout — a vendor outage is shared, not company-specific.
                    var snapshot = circuitBreakers.circuitBreaker(source.getAtsVendor().name())
                            .executeSupplier(() -> adapter.fetchSnapshot(source));
                    int stored = store(source, snapshot.jobs(), runId, snapshot.complete());
                    jobsFound += stored;
                    ok++;
                    log.info("Scrape: {} ({}) -> {} postings", source.getCompany().getName(),
                            source.getAtsVendor(), stored);
                } catch (RuntimeException e) {
                    failed++;
                    markFailure(source.getId());
                    log.warn("Scrape failed for {} ({}): {}", source.getCompany().getName(),
                            source.getAtsVendor(), e.toString());
                }
                processed++;
                stats.putAll(Map.of("processed", processed, "ok", ok, "failed", failed,
                        "skippedNoAdapter", skippedNoAdapter, "jobsFound", jobsFound));
                run.setStatsJson(new LinkedHashMap<>(stats));
                run = runs.save(run);
            }
            finish(run, failed == 0 ? PipelineRunStatus.SUCCEEDED : PipelineRunStatus.PARTIAL, null);
        } catch (RuntimeException e) {
            log.error("Scrape run {} failed", runId, e);
            finish(run, PipelineRunStatus.FAILED, e.toString());
        }
    }

    private int store(CareerSource source, List<RawJob> found, long runId, boolean completeBoard) {
        // A posting with no title or no description text isn't publishable — JobDiscovered requires both, and
        // fabricating placeholder text would be worse than skipping it.
        List<JobDiscovered> usable = found.stream()
                .filter(j -> j.title() != null && !j.title().isBlank() && j.jdRaw() != null && !j.jdRaw().isBlank())
                .map(j -> new JobDiscovered(source.getCompany().getId(), j.externalId(), j.title(), j.location(),
                        j.remoteType(), j.employmentType(), j.postedAt(), j.applyUrl(), j.jdRaw(),
                        source.getId(), runId))
                .toList();
        Integer stored = tx.execute(status -> {
            int updated = jdbc.sql("""
                    UPDATE career_source SET last_snapshot_run_id = :runId
                    WHERE id = :sourceId AND coalesce(last_snapshot_run_id, 0) < :runId
                    """).param("runId", runId).param("sourceId", source.getId()).update();
            if (updated == 0) return 0;
            if (completeBoard && usable.size() == found.size()) {
                List<String> keys = usable.stream().map(JobDiscovered::postingKey).distinct().toList();
                if (keys.isEmpty()) {
                    jdbc.sql("UPDATE job SET is_open = false WHERE career_source_id = :sourceId AND is_open")
                            .param("sourceId", source.getId()).update();
                } else {
                    jdbc.sql("""
                            UPDATE job SET is_open = false
                            WHERE career_source_id = :sourceId AND is_open AND posting_key NOT IN (:keys)
                            """).param("sourceId", source.getId()).param("keys", keys).update();
                }
            }
            for (JobDiscovered job : usable) {
                outbox.enqueue(Topics.JOBS_DISCOVERED, String.valueOf(source.getCompany().getId()), "company",
                        String.valueOf(source.getCompany().getId()), JobDiscovered.TYPE, job);
            }
            CareerSource managed = sources.getReferenceById(source.getId());
            managed.setLastOkAt(Instant.now());
            managed.setConsecutiveFailures(0);
            return usable.size();
        });
        if (completeBoard) {
            var cache = cacheManager.getCache(CacheConfig.JOBS_OPEN);
            if (cache != null) cache.clear();
        }
        return stored == null ? 0 : stored;
    }

    private void markFailure(Long sourceId) {
        tx.executeWithoutResult(status -> {
            CareerSource managed = sources.getReferenceById(sourceId);
            managed.setConsecutiveFailures(managed.getConsecutiveFailures() + 1);
        });
    }

    private void finish(PipelineRun run, PipelineRunStatus status, String error) {
        run.setStatus(status);
        run.setFinishedAt(Instant.now());
        run.setError(error);
        runs.save(run);
    }

    private void release(String token) {
        try {
            redis.execute(RELEASE, List.of(LOCK_KEY), token);
        } catch (RuntimeException e) {
            log.warn("Could not release {} (it expires on its own): {}", LOCK_KEY, e.toString());
        }
    }
}
