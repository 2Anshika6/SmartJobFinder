package com.jobfinder.ats;

import com.jobfinder.ats.AtsScanDtos.AtsDeltaView;
import com.jobfinder.ats.AtsScanDtos.ScanView;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequiredArgsConstructor
public class AtsScanController {

    private final AtsScanService scanService;

    @PostMapping("/api/jobs/{jobId}/ats-scan")
    @ResponseStatus(HttpStatus.CREATED)
    public ScanView scanMaster(@PathVariable Long jobId, @RequestParam Long userId) {
        return scanService.scanMasterBefore(jobId, userId);
    }

    /** Phase 10, the AFTER half — scans a tailored, PASSED variant. */
    @PostMapping("/api/resume/variants/{variantId}/ats-scan")
    @ResponseStatus(HttpStatus.CREATED)
    public ScanView scanVariant(@PathVariable Long variantId) {
        return scanService.scanVariantAfter(variantId);
    }

    @GetMapping("/api/jobs/{jobId}/ats-scan")
    public List<ScanView> history(@PathVariable Long jobId) {
        return scanService.history(jobId);
    }

    @GetMapping("/api/jobs/{jobId}/ats-delta")
    public AtsDeltaView delta(@PathVariable Long jobId) {
        return scanService.delta(jobId);
    }
}
