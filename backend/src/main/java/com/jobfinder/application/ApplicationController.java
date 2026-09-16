package com.jobfinder.application;

import com.jobfinder.application.ApplicationDtos.ApplicationView;
import com.jobfinder.application.ApplicationDtos.UpsertApplicationRequest;
import com.jobfinder.auth.CurrentUser;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequiredArgsConstructor
public class ApplicationController {

    private final ApplicationService applicationService;
    private final CurrentUser currentUser;

    @PutMapping("/api/jobs/{jobId}/application")
    public ApplicationView upsert(@PathVariable Long jobId, @Valid @RequestBody UpsertApplicationRequest request) {
        return applicationService.upsert(jobId, currentUser.id(), request);
    }

    @GetMapping("/api/jobs/{jobId}/application")
    public ResponseEntity<ApplicationView> get(@PathVariable Long jobId) {
        return ResponseEntity.of(applicationService.get(jobId, currentUser.id()));
    }

    @GetMapping("/api/applications")
    public List<ApplicationView> list(@RequestParam(required = false) ApplicationStatus status) {
        return applicationService.list(currentUser.id(), status);
    }
}
