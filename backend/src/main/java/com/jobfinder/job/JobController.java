package com.jobfinder.job;

import com.jobfinder.job.JobDtos.CreateJobRequest;
import com.jobfinder.job.JobDtos.FetchJobUrlRequest;
import com.jobfinder.job.JobDtos.JobDetail;
import com.jobfinder.job.JobDtos.JobSummary;
import com.jobfinder.job.JobDtos.JobUrlPreview;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Jobs are never updated or deleted through the API: scrapers mark them closed, and history is kept for
 * before/after comparisons.
 */
@RestController
@RequestMapping("/api/jobs")
@RequiredArgsConstructor
public class JobController {

    private final JobService jobService;
    private final JobUrlImportService jobUrlImportService;

    /**
     * Role-family filtering (Phase 5) is on by default - this is an engineering job feed, not a general one - and
     * can be turned off with {@code roleFilter=false}. {@code userYoe} additionally drops postings whose stated
     * minimum experience is out of reach (+1 year slack; JD minimums are aspirational).
     */
    @GetMapping
    public List<JobSummary> listOpenJobs(@RequestParam(defaultValue = "true") boolean roleFilter,
                                         @RequestParam(required = false) Integer userYoe) {
        return roleFilter || userYoe != null ? jobService.listFiltered(roleFilter, userYoe) : jobService.listOpen();
    }

    @GetMapping("/{id}")
    public ResponseEntity<JobDetail> getJob(@PathVariable Long id) {
        return ResponseEntity.of(jobService.get(id));
    }

    /** Fetches and extracts text from a job posting URL the user pasted in — a preview only, nothing is stored.
     *  The frontend pre-fills the add-job form from this so a bad title guess can be fixed before submitting,
     *  since jobs are never editable once created (see class doc). */
    @PostMapping("/fetch-preview")
    public JobUrlPreview fetchPreview(@Valid @RequestBody FetchJobUrlRequest request) {
        return jobUrlImportService.fetchPreview(request.url());
    }

    /** 201 when a new job was stored, 200 when the same JD already existed for that company. A newly stored job
     *  is extracted synchronously (skills, fit score) so it's immediately useful — unlike the bulk scrape
     *  pipeline, this is one job at a time, so waiting a few seconds for the ai-service call is acceptable. */
    @PostMapping
    public ResponseEntity<JobDetail> addJob(@Valid @RequestBody CreateJobRequest request) {
        var result = jobService.createManual(request);
        if (!result.created()) {
            return ResponseEntity.ok(result.job());
        }
        Long jobId = result.job().summary().id();
        jobService.extractSkillsFor(jobId);
        return ResponseEntity.status(HttpStatus.CREATED).body(jobService.get(jobId).orElseThrow());
    }
}
