package com.jobfinder.job;

import com.jobfinder.job.JobDtos.CreateJobRequest;
import com.jobfinder.job.JobDtos.JobDetail;
import com.jobfinder.job.JobDtos.JobSummary;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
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

    @GetMapping
    public List<JobSummary> listOpenJobs() {
        return jobService.listOpen();
    }

    @GetMapping("/{id}")
    public ResponseEntity<JobDetail> getJob(@PathVariable Long id) {
        return ResponseEntity.of(jobService.get(id));
    }

    /** 201 when a new job was stored, 200 when the same JD already existed for that company. */
    @PostMapping
    public ResponseEntity<JobDetail> addJob(@Valid @RequestBody CreateJobRequest request) {
        var result = jobService.createManual(request);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.job());
    }
}
