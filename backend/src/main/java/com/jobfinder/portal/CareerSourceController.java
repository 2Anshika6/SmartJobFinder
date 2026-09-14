package com.jobfinder.portal;

import com.jobfinder.company.AtsVendor;
import com.jobfinder.company.CareerSource;
import com.jobfinder.company.CareerSourceRepository;
import com.jobfinder.company.Company;
import com.jobfinder.company.CompanyRepository;
import com.jobfinder.company.Confidence;
import com.jobfinder.company.ReviewStatus;
import com.jobfinder.company.ScrapeStrategy;
import jakarta.persistence.EntityNotFoundException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Review workflow for career sources. Resolution proposes; a human approves, rejects, or adds a source by hand.
 * Scrapers (Phase 4b) read only APPROVED sources.
 */
@RestController
@RequestMapping("/api/career-sources")
@RequiredArgsConstructor
public class CareerSourceController {

    private final CareerSourceRepository sources;
    private final CompanyRepository companies;
    private final PortalResolutionService resolution;

    public record SourceView(Long id, Long companyId, String companyName, AtsVendor atsVendor, String portalUrl,
                             String apiEndpoint, String boardToken, ScrapeStrategy scrapeStrategy,
                             ReviewStatus reviewStatus, Confidence confidence, String evidence, Instant verifiedAt) {

        static SourceView from(CareerSource s) {
            return new SourceView(s.getId(), s.getCompany().getId(), s.getCompany().getName(), s.getAtsVendor(),
                    s.getPortalUrl(), s.getApiEndpoint(), s.getBoardToken(), s.getScrapeStrategy(),
                    s.getReviewStatus(), s.getConfidence(), s.getEvidence(), s.getVerifiedAt());
        }
    }

    /** Optional override when approving, e.g. switching a Workday source from JSON_POST to MANUAL. */
    public record ApproveRequest(ScrapeStrategy scrapeStrategy) {
    }

    public record ManualSourceRequest(@NotNull Long companyId, @NotNull AtsVendor atsVendor,
                                      @NotBlank @Pattern(regexp = "https?://\\S+") String portalUrl,
                                      @Pattern(regexp = "https?://\\S+") String apiEndpoint,
                                      String boardToken, @NotNull ScrapeStrategy scrapeStrategy) {
    }

    public record Coverage(int companies, int withApprovedSource, int pendingReviewOnly, List<String> noSource) {
    }

    @PostMapping("/resolve")
    public ResponseEntity<Map<String, Object>> resolve(@RequestParam(defaultValue = "false") boolean force) {
        long runId = resolution.start(force);
        return ResponseEntity.accepted().body(Map.of("runId", runId, "status", "/api/pipeline-runs/" + runId));
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<SourceView> list(@RequestParam(required = false) ReviewStatus status) {
        List<CareerSource> found = status == null
                ? sources.findAllByOrderByCompanyNameAscIdAsc()
                : sources.findByReviewStatusOrderByCompanyNameAscIdAsc(status);
        return found.stream().map(SourceView::from).toList();
    }

    @GetMapping("/coverage")
    @Transactional(readOnly = true)
    public Coverage coverage() {
        List<Company> all = companies.findAllByOrderByNameAsc();
        Set<Long> any = sources.findCompanyIdsWithAnySource();
        Set<Long> approved = sources.findCompanyIdsWithApprovedSource();
        return new Coverage(all.size(), approved.size(),
                (int) any.stream().filter(id -> !approved.contains(id)).count(),
                all.stream().filter(c -> !any.contains(c.getId())).map(Company::getName).toList());
    }

    @PostMapping("/{id}/approve")
    @Transactional
    public SourceView approve(@PathVariable Long id, @RequestBody(required = false) ApproveRequest request) {
        CareerSource source = find(id);
        if (request != null && request.scrapeStrategy() != null) {
            source.setScrapeStrategy(request.scrapeStrategy());
        }
        source.setReviewStatus(ReviewStatus.APPROVED);
        source.setVerifiedAt(Instant.now());
        return SourceView.from(source);
    }

    @PostMapping("/{id}/reject")
    @Transactional
    public SourceView reject(@PathVariable Long id) {
        CareerSource source = find(id);
        source.setReviewStatus(ReviewStatus.REJECTED);
        source.setVerifiedAt(null);
        return SourceView.from(source);
    }

    /** For portals resolution couldn't find. A human entered it, so it is approved on creation. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public SourceView addManually(@Valid @RequestBody ManualSourceRequest request) {
        Company company = companies.findById(request.companyId())
                .orElseThrow(() -> new EntityNotFoundException("Company " + request.companyId() + " not found"));
        CareerSource source = new CareerSource();
        source.setCompany(company);
        source.setAtsVendor(request.atsVendor());
        source.setPortalUrl(request.portalUrl());
        source.setApiEndpoint(request.apiEndpoint());
        source.setBoardToken(request.boardToken());
        source.setScrapeStrategy(request.scrapeStrategy());
        source.setEvidence("Added manually");
        source.setReviewStatus(ReviewStatus.APPROVED);
        source.setVerifiedAt(Instant.now());
        return SourceView.from(sources.saveAndFlush(source));
    }

    @ExceptionHandler(PortalResolutionService.AlreadyRunningException.class)
    ProblemDetail alreadyRunning(PortalResolutionService.AlreadyRunningException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
    }

    private CareerSource find(Long id) {
        return sources.findById(id).orElseThrow(() -> new EntityNotFoundException("Career source " + id + " not found"));
    }
}
