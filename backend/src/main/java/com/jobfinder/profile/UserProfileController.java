package com.jobfinder.profile;

import com.jobfinder.profile.ProfileDtos.ConfirmSkillRequest;
import com.jobfinder.profile.ProfileDtos.ProfileView;
import com.jobfinder.profile.ProfileDtos.SkillView;
import com.jobfinder.profile.ProfileDtos.UpsertProfileRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/profile")
@RequiredArgsConstructor
public class UserProfileController {

    private final UserProfileService service;

    @PostMapping
    public ProfileView upsert(@Valid @RequestBody UpsertProfileRequest request) {
        return service.upsert(request);
    }

    @GetMapping
    public List<ProfileView> list() {
        return service.list();
    }

    @GetMapping("/{id}")
    public ResponseEntity<ProfileView> get(@PathVariable Long id) {
        return ResponseEntity.of(service.get(id));
    }

    @GetMapping("/{id}/skills")
    public List<SkillView> skills(@PathVariable Long id) {
        return service.listSkills(id);
    }

    /** The proficiency confirmation step Phase 7 calls for: the parse only ever seeds a skill name, never a level. */
    @PutMapping("/{id}/skills/{skillId}")
    public SkillView confirmSkill(@PathVariable Long id, @PathVariable Long skillId,
                                  @Valid @RequestBody ConfirmSkillRequest request) {
        return service.confirmSkill(id, skillId, request);
    }
}
