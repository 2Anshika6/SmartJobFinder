package com.jobfinder.scrape;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Phase 12. Triggers the same {@link JobScrapeService#start()} a manual {@code POST /api/scrape} would, behind
 * the same Redis lock — so this is safe to fire even if a manual run (or, once this runs on more than one
 * instance, another instance's nightly trigger) is already in flight; the second attempt just no-ops.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NightlyScrapeScheduler {

    private final JobScrapeService scrapeService;

    @Scheduled(cron = "${jobfit.scrape.nightly-cron:0 0 2 * * *}")
    public void triggerNightlyScrape() {
        try {
            long runId = scrapeService.start();
            log.info("Nightly scrape started as pipeline_run {}", runId);
        } catch (JobScrapeService.AlreadyRunningException e) {
            log.info("Nightly scrape skipped: a scrape run is already in progress");
        }
    }
}
