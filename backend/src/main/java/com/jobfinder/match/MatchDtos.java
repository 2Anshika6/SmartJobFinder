package com.jobfinder.match;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public final class MatchDtos {

    private MatchDtos() {
    }

    public record MatchView(Long jobId, String jobTitle, Long companyId, String companyName, BigDecimal fitScore,
                            Map<String, Object> subscores, List<String> matchedSkills, List<String> partialSkills,
                            List<String> missingSkills, Recommendation recommendation, Instant computedAt) {

        static MatchView from(JobMatch m) {
            return new MatchView(m.getJob().getId(), m.getJob().getTitle(), m.getJob().getCompany().getId(),
                    m.getJob().getCompany().getName(), m.getFitScore(), m.getSubscoresJson(), m.getMatchedSkills(),
                    m.getPartialSkills(), m.getMissingSkills(), m.getRecommendation(), m.getComputedAt());
        }
    }

    /** How many currently-open jobs each missing skill would unlock, ranked highest-impact first — "the most
     *  genuinely useful output in the system" per the plan. */
    public record SkillGapEntry(String skill, long jobCount) {
    }

    public record RecomputeResult(Long userId, int jobsScored) {
    }
}
