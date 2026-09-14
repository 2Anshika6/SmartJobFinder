package com.jobfinder.scrape;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Triggers Phase 4b: fetch every APPROVED career source through its vendor adapter, publish to jobs.discovered. */
@RestController
@RequestMapping("/api/scrape")
@RequiredArgsConstructor
public class ScrapeController {

    private final JobScrapeService scrapeService;

    @PostMapping
    public ResponseEntity<Map<String, Object>> start() {
        long runId = scrapeService.start();
        return ResponseEntity.accepted().body(Map.of("runId", runId, "status", "/api/pipeline-runs/" + runId));
    }

    @ExceptionHandler(JobScrapeService.AlreadyRunningException.class)
    ProblemDetail alreadyRunning(JobScrapeService.AlreadyRunningException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
    }
}
