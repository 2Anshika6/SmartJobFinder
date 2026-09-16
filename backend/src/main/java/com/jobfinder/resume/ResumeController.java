package com.jobfinder.resume;

import com.jobfinder.auth.CurrentUser;
import com.jobfinder.resume.ResumeDtos.ResumeMasterView;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/profile/me/resume")
@RequiredArgsConstructor
public class ResumeController {

    private final ResumeService resumeService;
    private final CurrentUser currentUser;

    @PostMapping
    public ResumeMasterView upload(@RequestParam("file") MultipartFile file) {
        return resumeService.upload(currentUser.id(), file);
    }

    @GetMapping
    public ResponseEntity<ResumeMasterView> latest() {
        return ResponseEntity.of(resumeService.latest(currentUser.id()));
    }
}
