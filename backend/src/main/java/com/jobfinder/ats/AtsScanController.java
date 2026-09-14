package com.jobfinder.ats;

import com.jobfinder.ats.AtsScanDtos.ScanView;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/jobs/{jobId}/ats-scan")
@RequiredArgsConstructor
public class AtsScanController {

    private final AtsScanService scanService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ScanView scan(@PathVariable Long jobId, @RequestParam Long userId) {
        return scanService.scanMasterBefore(jobId, userId);
    }

    @GetMapping
    public List<ScanView> history(@PathVariable Long jobId) {
        return scanService.history(jobId);
    }
}
