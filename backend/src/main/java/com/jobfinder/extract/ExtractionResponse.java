package com.jobfinder.extract;

import com.jobfinder.job.RequirementLevel;

import java.math.BigDecimal;
import java.util.List;

/** Shape of the ai-service's {@code POST /extract} response. Field names are camelCase on both sides. */
public record ExtractionResponse(
        Short minYoe,
        Short maxYoe,
        List<SkillHit> skills,
        List<String> responsibilities,
        boolean llmUsed,
        boolean degraded,
        int promptVersion) {

    public record SkillHit(
            String skill,
            String category,
            RequirementLevel requirement,
            BigDecimal confidence,
            String evidenceSpan,
            String source) {
    }
}
