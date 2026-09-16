package com.jobfinder.profile;

import com.jobfinder.events.Topics;
import com.jobfinder.outbox.OutboxWriter;
import com.jobfinder.profile.ProfileDtos.ConfirmSkillRequest;
import com.jobfinder.profile.ProfileDtos.ProfileView;
import com.jobfinder.profile.ProfileDtos.SkillView;
import com.jobfinder.profile.ProfileDtos.UpdateProfileRequest;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UserProfileService {

    private final UserProfileRepository profiles;
    private final UserSkillRepository skills;
    private final OutboxWriter outbox;

    /** Editing your own profile — the row itself was created at registration (see AuthService), so this only
     *  ever updates an existing one. */
    @Transactional
    public ProfileView updateProfile(Long userId, UpdateProfileRequest request) {
        UserProfile profile = profiles.findById(userId)
                .orElseThrow(() -> new EntityNotFoundException("Profile " + userId + " not found"));
        profile.setName(request.name());
        profile.setTotalYoe(request.totalYoe());
        profile.setTargetRoles(request.targetRoles() == null ? List.of() : request.targetRoles());
        profile.setTargetLocations(request.targetLocations() == null ? List.of() : request.targetLocations());
        publishUpdated(profile.getId());
        return ProfileView.from(profile);
    }

    public Optional<ProfileView> get(Long id) {
        return profiles.findById(id).map(ProfileView::from);
    }

    public List<SkillView> listSkills(Long userId) {
        return skills.findByUserId(userId).stream().map(SkillView::from).toList();
    }

    /**
     * Adds skills the resume parse found that the user doesn't already have, all at zero proficiency (null):
     * seeding never invents a proficiency level, only the user confirming in the UI does (Phase 7's own rule,
     * same as the claim guard elsewhere — the system states only what it can attribute).
     */
    @Transactional
    public List<SkillView> seedFromParse(Long userId, List<String> skillNames, List<String> categories) {
        UserProfile user = profiles.getReferenceById(userId);
        var existing = skills.findByUserId(userId).stream()
                .map(s -> s.getSkill().toLowerCase(java.util.Locale.ROOT)).collect(java.util.stream.Collectors.toSet());
        List<UserSkill> created = new ArrayList<>();
        for (int i = 0; i < skillNames.size(); i++) {
            String name = skillNames.get(i);
            if (!existing.add(name.toLowerCase(java.util.Locale.ROOT))) {
                continue;
            }
            UserSkill skill = new UserSkill();
            skill.setUser(user);
            skill.setSkill(name);
            skill.setCategory(categories.get(i));
            created.add(skill);
        }
        skills.saveAll(created);
        return created.stream().map(SkillView::from).toList();
    }

    @Transactional
    public SkillView confirmSkill(Long userId, Long skillId, ConfirmSkillRequest request) {
        UserSkill skill = skills.findById(skillId)
                .filter(s -> s.getUser().getId().equals(userId))
                .orElseThrow(() -> new EntityNotFoundException("Skill " + skillId + " not found for user " + userId));
        skill.setProficiency(request.proficiency());
        skill.setYears(request.years());
        skill.setLastUsedAt(request.lastUsedAt());
        publishUpdated(userId);
        return SkillView.from(skill);
    }

    private void publishUpdated(Long userId) {
        outbox.enqueue(Topics.PROFILE_UPDATED, String.valueOf(userId), "user_profile", String.valueOf(userId),
                ProfileUpdated.TYPE, new ProfileUpdated(userId));
    }
}
