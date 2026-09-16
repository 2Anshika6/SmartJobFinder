package com.jobfinder.profile;

import com.jobfinder.auth.CurrentUser;
import com.jobfinder.profile.ProfileDtos.ConfirmSkillRequest;
import com.jobfinder.profile.ProfileDtos.ProfileView;
import com.jobfinder.profile.ProfileDtos.SkillView;
import com.jobfinder.profile.ProfileDtos.UpdateProfileRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** "me" throughout, never a numeric id — there is exactly one profile you're allowed to see or edit: your own,
 *  resolved from the JWT (see CurrentUser). */
@RestController
@RequestMapping("/api/profile/me")
@RequiredArgsConstructor
public class UserProfileController {

    private final UserProfileService service;
    private final CurrentUser currentUser;

    @GetMapping
    public ResponseEntity<ProfileView> get() {
        return ResponseEntity.of(service.get(currentUser.id()));
    }

    @PutMapping
    public ProfileView update(@Valid @RequestBody UpdateProfileRequest request) {
        return service.updateProfile(currentUser.id(), request);
    }

    @GetMapping("/skills")
    public List<SkillView> skills() {
        return service.listSkills(currentUser.id());
    }

    /** The proficiency confirmation step Phase 7 calls for: the parse only ever seeds a skill name, never a level. */
    @PutMapping("/skills/{skillId}")
    public SkillView confirmSkill(@PathVariable Long skillId, @Valid @RequestBody ConfirmSkillRequest request) {
        return service.confirmSkill(currentUser.id(), skillId, request);
    }
}
