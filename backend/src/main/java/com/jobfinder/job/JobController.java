package com.jobfinder.job;

import com.jobfinder.auth.CurrentUser;
import com.jobfinder.job.JobDtos.CreateJobRequest;
import com.jobfinder.job.JobDtos.FetchJobUrlRequest;
import com.jobfinder.job.JobDtos.JobDetail;
import com.jobfinder.job.JobDtos.JobSummary;
import com.jobfinder.job.JobDtos.JobUrlPreview;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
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
 * before/after comparisons. Dismissing (below) is the exception that proves the rule - it hides a job from one
 * user's own feed without touching the job row at all.
 */
@RestController
@RequestMapping("/api/jobs")
@RequiredArgsConstructor
public class JobController {

    private final JobService jobService;
    private final JobUrlImportService jobUrlImportService;
    private final CurrentUser currentUser;

    /**
     * Role-family filtering (Phase 5) is on by default - this is an engineering job feed, not a general one - and
     * can be turned off with {@code roleFilter=false}. {@code userYoe} additionally drops postings whose stated
     * minimum experience is out of reach (+1 year slack; JD minimums are aspirational). Always excludes jobs the
     * caller has dismissed.
     */
    @GetMapping
    public List<JobSummary> listOpenJobs(@RequestParam(defaultValue = "true") boolean roleFilter,
                                         @RequestParam(required = false) Integer userYoe) {
        return jobService.listFiltered(roleFilter, userYoe, currentUser.id());
    }

    /** Hides this job from the caller's own feed. Idempotent; never touches the job itself. */
    @PostMapping("/{id}/dismiss")
    public ResponseEntity<Void> dismiss(@PathVariable Long id) {
        jobService.dismiss(id, currentUser.id());
        return ResponseEntity.noContent().build();
    }

    /** Undoes a dismiss. Idempotent. */
    @DeleteMapping("/{id}/dismiss")
    public ResponseEntity<Void> undismiss(@PathVariable Long id) {
        jobService.undismiss(id, currentUser.id());
        return ResponseEntity.noContent().build();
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

    /** Returns 201 for a new job and 200 for a duplicate. Extraction runs from the persisted outbox event. */
    @PostMapping
    public ResponseEntity<JobDetail> addJob(@Valid @RequestBody CreateJobRequest request) {
        var result = jobService.createManual(request);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.job());
    }
}
