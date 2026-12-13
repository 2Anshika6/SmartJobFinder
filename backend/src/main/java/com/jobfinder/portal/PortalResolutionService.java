package com.jobfinder.portal;

import com.jobfinder.company.CareerSource;
import com.jobfinder.company.CareerSourceRepository;
import com.jobfinder.company.Company;
import com.jobfinder.company.CompanyRepository;
import com.jobfinder.company.ReviewStatus;
import com.jobfinder.pipeline.PipelineRun;
import com.jobfinder.pipeline.PipelineRunRepository;
import com.jobfinder.pipeline.PipelineRunRecovery;
import com.jobfinder.pipeline.PipelineRunStatus;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Runs portal resolution over the company list in the background. One run at a time across all instances, enforced
 * by a Redis lock. Each company commits separately, so a crash or restart keeps everything resolved so far, and a
 * re-run skips companies that already have candidates unless forced.
 */
@Slf4j
@Service
public class PortalResolutionService {

    public static final String RUN_KIND = "PORTAL_RESOLUTION";
    static final String LOCK_KEY = "lock:portal-resolution";

    /** Deletes the lock only if we still own it, so an expired-then-reacquired lock is never released by us. */
    private static final RedisScript<Long> RELEASE = RedisScript.of(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) else return 0 end",
            Long.class);

    public static class AlreadyRunningException extends RuntimeException {
        AlreadyRunningException() {
            super("A portal resolution run is already in progress");
        }
    }

    private final PortalResolver resolver;
    private final CompanyRepository companies;
    private final CareerSourceRepository sources;
    private final PipelineRunRepository runs;
    private final TransactionTemplate tx;
    private final StringRedisTemplate redis;
    private final TaskExecutor executor;
    private final PipelineRunRecovery recovery;

    public PortalResolutionService(PortalResolver resolver, CompanyRepository companies,
                                   CareerSourceRepository sources, PipelineRunRepository runs,
                                   TransactionTemplate tx, StringRedisTemplate redis,
                                   @Qualifier("applicationTaskExecutor") TaskExecutor executor, PipelineRunRecovery recovery) {
        this.resolver = resolver;
        this.companies = companies;
        this.sources = sources;
        this.runs = runs;
        this.tx = tx;
        this.redis = redis;
        this.executor = executor;
        this.recovery = recovery;
    }

    /** Starts a run and returns its id immediately; progress is visible on the pipeline_run row. */
    public long start(boolean force) {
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
                    resolveAll(runId, force, lockToken);
                } finally {
                    release(lockToken);
                }
            });
        } catch (RuntimeException e) {
            release(lockToken);
            finish(run, PipelineRunStatus.FAILED, "Portal resolution worker could not be started");
            throw e;
        }
        return runId;
    }

    /** Synchronous body of a run. Package-visible for tests. */
    void resolveAll(long runId, boolean force) {
        resolveAll(runId, force, null);
    }

    private void resolveAll(long runId, boolean force, String lockToken) {
        PipelineRun run = runs.findById(runId).orElseThrow();
        Map<String, Object> stats = new LinkedHashMap<>();
        int processed = 0, resolved = 0, unresolved = 0, candidates = 0, failed = 0;
        try {
            Set<Long> skip = force ? Set.of() : sources.findCompanyIdsWithAnySource();
            List<Company> todo = companies.findAllByOrderByNameAsc().stream()
                    .filter(c -> !skip.contains(c.getId()))
                    .toList();
            stats.put("companies", todo.size());
            stats.put("skippedAlreadyResolved", skip.size());

            for (Company company : todo) {
                recovery.heartbeat(run, LOCK_KEY, lockToken);
                try {
                    List<PortalCandidate> found = resolver.resolve(company.getName());
                    int stored = store(company.getId(), found);
                    candidates += stored;
                    if (found.isEmpty()) {
                        unresolved++;
                    } else {
                        resolved++;
                    }
                    log.info("Portal resolution: {} -> {}", company.getName(), found.isEmpty() ? "nothing found"
                            : found.stream().map(c -> c.vendor() + "/" + c.boardToken() + " " + c.confidence()).toList());
                } catch (RuntimeException e) {
                    failed++;
                    log.warn("Portal resolution failed for {}: {}", company.getName(), e.toString());
                }
                processed++;
                stats.putAll(Map.of("processed", processed, "resolved", resolved, "unresolved", unresolved,
                        "candidatesStored", candidates, "failed", failed));
                run.setStatsJson(new LinkedHashMap<>(stats));
                run = runs.save(run); // progress is visible while the run is going
            }
            finish(run, failed == 0 ? PipelineRunStatus.SUCCEEDED : PipelineRunStatus.PARTIAL, null);
        } catch (RuntimeException e) {
            log.error("Portal resolution run {} failed", runId, e);
            finish(run, PipelineRunStatus.FAILED, e.toString());
        }
    }

    private int store(long companyId, List<PortalCandidate> found) {
        Integer stored = tx.execute(status -> {
            Company company = companies.getReferenceById(companyId);
            int count = 0;
            for (PortalCandidate c : found) {
                if (sources.existsByCompanyIdAndPortalUrl(companyId, c.portalUrl())) {
                    continue; // keep whatever a reviewer already decided about this URL
                }
                CareerSource source = new CareerSource();
                source.setCompany(company);
                source.setAtsVendor(c.vendor());
                source.setBoardToken(c.boardToken());
                source.setPortalUrl(c.portalUrl());
                source.setApiEndpoint(c.apiEndpoint());
                source.setScrapeStrategy(c.strategy());
                source.setConfidence(c.confidence());
                source.setEvidence(c.evidence());
                source.setReviewStatus(ReviewStatus.PENDING);
                sources.save(source);
                count++;
            }
            return count;
        });
        return stored == null ? 0 : stored;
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
