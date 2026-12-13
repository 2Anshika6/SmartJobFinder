package com.jobfinder.resume;

import com.jobfinder.auth.CurrentUser;
import com.jobfinder.resume.ResumeDtos.ResumeVariantView;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class ResumeVariantController {
    public record DownloadLink(String url) {
    }

    private final ResumeTailorService tailorService;
    private final CurrentUser currentUser;

    /** Starts tailoring asynchronously (a Kafka round trip through the ai-service); poll GET for the result. */
    @PostMapping("/api/jobs/{jobId}/tailor")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ResumeVariantView tailor(@PathVariable Long jobId) {
        return tailorService.requestTailoring(jobId, currentUser.id());
    }

    @GetMapping("/api/resume/variants/{id}")
    public ResponseEntity<ResumeVariantView> get(@PathVariable Long id) {
        return tailorService.get(id, currentUser.id()).map(ResponseEntity::ok)
                .orElseThrow(() -> new EntityNotFoundException("Resume variant " + id + " not found"));
    }

    @GetMapping("/api/resume/variants/{id}/download")
    public ResponseEntity<DownloadLink> download(@PathVariable Long id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new DownloadLink(tailorService.download(id, currentUser.id())));
    }
}
