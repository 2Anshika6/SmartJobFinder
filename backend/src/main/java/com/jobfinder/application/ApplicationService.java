package com.jobfinder.application;

import com.jobfinder.application.ApplicationDtos.ApplicationView;
import com.jobfinder.application.ApplicationDtos.UpsertApplicationRequest;
import com.jobfinder.job.Job;
import com.jobfinder.job.JobRepository;
import com.jobfinder.resume.ResumeVariantRepository;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Tracking only (D3) — this never submits an application on the user's behalf, it just remembers what they
 *  did, kanban-board style (Phase 11). */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ApplicationService {

    private final JobApplicationRepository applications;
    private final JobRepository jobs;
    private final ResumeVariantRepository resumeVariants;

    @Transactional
    public ApplicationView upsert(Long jobId, Long userId, UpsertApplicationRequest request) {
        JobApplication application = applications.findByJobIdAndUserId(jobId, userId).orElseGet(() -> {
            Job job = jobs.findById(jobId)
                    .orElseThrow(() -> new EntityNotFoundException("Job " + jobId + " not found"));
            JobApplication created = new JobApplication();
            created.setJob(job);
            created.setUserId(userId);
            return created;
        });

        boolean enteringApplied = request.status() == ApplicationStatus.APPLIED
                && application.getStatus() != ApplicationStatus.APPLIED;
        application.setStatus(request.status());
        if (request.variantId() != null) {
            application.setVariant(resumeVariants.findByIdAndMasterUserIdAndJobId(request.variantId(), userId, jobId)
                    .orElseThrow(() -> new EntityNotFoundException("Resume variant " + request.variantId() + " not found")));
        }
        if (request.notes() != null) {
            application.setNotes(request.notes());
        }
        if (enteringApplied && application.getAppliedAt() == null) {
            application.setAppliedAt(Instant.now());
        }
        return ApplicationView.from(applications.save(application));
    }

    public List<ApplicationView> list(Long userId, ApplicationStatus status) {
        List<JobApplication> found = status == null
                ? applications.findByUserId(userId)
                : applications.findByUserIdAndStatus(userId, status);
        return found.stream().map(ApplicationView::from).toList();
    }

    public Optional<ApplicationView> get(Long jobId, Long userId) {
        return applications.findByJobIdAndUserId(jobId, userId).map(ApplicationView::from);
    }
}
