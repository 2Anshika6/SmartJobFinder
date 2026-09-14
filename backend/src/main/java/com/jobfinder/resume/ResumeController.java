package com.jobfinder.resume;

import com.jobfinder.resume.ResumeDtos.ResumeMasterView;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/profile/{userId}/resume")
@RequiredArgsConstructor
public class ResumeController {

    private final ResumeService resumeService;

    @PostMapping
    public ResumeMasterView upload(@PathVariable Long userId, @RequestParam("file") MultipartFile file) {
        return resumeService.upload(userId, file);
    }

    @GetMapping
    public ResponseEntity<ResumeMasterView> latest(@PathVariable Long userId) {
        return ResponseEntity.of(resumeService.latest(userId));
    }
}
