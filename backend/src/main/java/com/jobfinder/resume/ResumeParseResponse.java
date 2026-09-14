package com.jobfinder.resume;

import java.util.List;
import java.util.Map;

/** Shape of the ai-service's {@code POST /resume/parse} response. */
public record ResumeParseResponse(
        Contact contact,
        Map<String, String> sections,
        List<String> bullets,
        List<SkillHit> skills,
        String rawText,
        Integer estimatedTotalYoe) {

    public record Contact(String email, String phone, String linkedin, String github) {
    }

    public record SkillHit(String skill, String category, String evidenceSpan) {
    }
}
