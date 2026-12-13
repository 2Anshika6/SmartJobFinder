package com.jobfinder.match;

import com.jobfinder.job.Job;
import com.jobfinder.job.JobTech;
import com.jobfinder.job.RequirementLevel;
import com.jobfinder.profile.UserProfile;
import com.jobfinder.profile.UserSkill;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Phase 8a. Deterministic code, never an LLM (D1): the LLM only extracted the skills and responsibilities this
 * reads, so the score is reproducible and every component of it is explainable. Weights and thresholds are
 * pinned to {@link #VERSION}; changing either is a new version, never a silent reinterpretation of old scores.
 */
@Component
@RequiredArgsConstructor
public class FitScorer {

    public static final String VERSION = "v1";

    private static final double W_REQUIRED = 45;
    private static final double W_EXPERIENCE = 20;
    private static final double W_RESPONSIBILITY = 15;
    private static final double W_DOMAIN = 10;
    private static final double W_PREFERRED = 10;

    private final TextOverlapScorer overlapScorer;

    public record Result(BigDecimal fitScore, Map<String, Object> subscores, List<String> matchedSkills,
                         List<String> partialSkills, List<String> missingSkills, Recommendation recommendation) {
    }

    public Result score(Job job, List<JobTech> jobSkills, UserProfile user, List<UserSkill> userSkills,
                        List<String> resumeBullets, TextOverlapScorer.Corpus corpus) {
        Map<String, UserSkill> byName = userSkills.stream()
                .collect(Collectors.toMap(s -> s.getSkill().toLowerCase(Locale.ROOT), s -> s, (a, b) -> a));

        List<JobTech> required = jobSkills.stream().filter(s -> s.getRequirement() == RequirementLevel.REQUIRED).toList();
        List<JobTech> preferred = jobSkills.stream().filter(s -> s.getRequirement() == RequirementLevel.PREFERRED).toList();

        double requiredScore = coverageScore(required, byName);
        double preferredScore = coverageScore(preferred, byName);
        double experienceScore = experienceScore(job, user);
        double responsibilityScore = overlapScorer.similarity(corpus, String.join(". ", job.getResponsibilities()),
                String.join(". ", resumeBullets));
        double domainScore = domainScore(jobSkills, userSkills);

        double total = requiredScore * W_REQUIRED + experienceScore * W_EXPERIENCE
                + responsibilityScore * W_RESPONSIBILITY + domainScore * W_DOMAIN + preferredScore * W_PREFERRED;
        BigDecimal fitScore = BigDecimal.valueOf(total / 100.0).setScale(2, RoundingMode.HALF_UP);

        Map<String, Object> subscores = new LinkedHashMap<>();
        subscores.put("requiredSkillCoverage", round(requiredScore));
        subscores.put("experienceMatch", round(experienceScore));
        subscores.put("responsibilityOverlap", round(responsibilityScore));
        subscores.put("domainMatch", round(domainScore));
        subscores.put("preferredSkillCoverage", round(preferredScore));

        List<String> matched = new ArrayList<>();
        List<String> partial = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (JobTech skill : jobSkills) {
            switch (classify(skill, byName)) {
                case MATCHED -> matched.add(skill.getSkill());
                case PARTIAL -> partial.add(skill.getSkill());
                case MISSING -> missing.add(skill.getSkill());
            }
        }

        return new Result(fitScore, subscores, matched, partial, missing, recommendationFor(fitScore));
    }

    private enum SkillStatus { MATCHED, PARTIAL, MISSING }

    private static SkillStatus classify(JobTech skill, Map<String, UserSkill> byName) {
        UserSkill us = byName.get(skill.getSkill().toLowerCase(Locale.ROOT));
        if (us == null) {
            return SkillStatus.MISSING;
        }
        return (us.getProficiency() != null && us.getProficiency() >= 3) ? SkillStatus.MATCHED : SkillStatus.PARTIAL;
    }

    /** 100 when the job states none of this requirement level — nothing to be short on. Otherwise the mean of
     *  each skill's weight: matched (proficiency 3-5, recency-decayed) scores 0.8-1.0, partial 0.4, missing 0. */
    private static double coverageScore(List<JobTech> skills, Map<String, UserSkill> byName) {
        if (skills.isEmpty()) {
            return 100.0;
        }
        double total = 0;
        for (JobTech skill : skills) {
            UserSkill us = byName.get(skill.getSkill().toLowerCase(Locale.ROOT));
            double weight;
            if (us == null) {
                weight = 0.0;
            } else if (us.getProficiency() == null || us.getProficiency() < 3) {
                weight = 0.4;
            } else {
                weight = (0.8 + 0.1 * (us.getProficiency() - 3)) * recencyMultiplier(us);
            }
            total += weight;
        }
        return Math.min(100.0, (total / skills.size()) * 100.0);
    }

    private static double recencyMultiplier(UserSkill skill) {
        if (skill.getLastUsedAt() == null) {
            return 1.0; // unknown recency is never penalized — absence of data isn't evidence of staleness
        }
        long years = ChronoUnit.YEARS.between(skill.getLastUsedAt(), LocalDate.now());
        if (years <= 2) return 1.0;
        if (years <= 4) return 0.85;
        if (years <= 6) return 0.7;
        return 0.5;
    }

    /** 100 when the JD states no range at all, or the user's total YoE is unset (nothing to judge either way).
     *  Otherwise 100 only when the user's YoE actually falls inside [minYoe, maxYoe] — being short of the
     *  minimum and being past the stated maximum both cost points, instead of only the minimum ever mattering. */
    private static double experienceScore(Job job, UserProfile user) {
        if ((job.getMinYoe() == null && job.getMaxYoe() == null) || user.getTotalYoe() == null) {
            return 100.0;
        }
        double userYoe = user.getTotalYoe().doubleValue();
        double min = job.getMinYoe() == null ? 0.0 : job.getMinYoe();
        double max = job.getMaxYoe() == null ? Double.MAX_VALUE : job.getMaxYoe();
        if (userYoe >= min && userYoe <= max) {
            return 100.0;
        }
        double gap = userYoe < min ? min - userYoe : userYoe - max;
        return Math.max(0.0, 100.0 - gap * 25.0);
    }

    /** How many of the job's skill categories (language, framework, database, cloud, tool, practice) the user
     *  has at least one skill in. A deliberately coarse "have you worked across the domains this role touches"
     *  signal, not a claim about depth — depth is what the skill-coverage subscores already measure. */
    private static double domainScore(List<JobTech> jobSkills, List<UserSkill> userSkills) {
        var jobCategories = jobSkills.stream().map(JobTech::getCategory).filter(java.util.Objects::nonNull)
                .collect(Collectors.toSet());
        if (jobCategories.isEmpty()) {
            return 100.0;
        }
        var userCategories = userSkills.stream().map(UserSkill::getCategory).filter(java.util.Objects::nonNull)
                .collect(Collectors.toSet());
        long overlap = jobCategories.stream().filter(userCategories::contains).count();
        return (overlap * 100.0) / jobCategories.size();
    }

    private static Recommendation recommendationFor(BigDecimal fitScore) {
        double score = fitScore.doubleValue();
        if (score >= 75) return Recommendation.STRONG_FIT;
        if (score >= 50) return Recommendation.STRETCH;
        return Recommendation.SKIP;
    }

    private static double round(double v) {
        return BigDecimal.valueOf(v).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }
}
