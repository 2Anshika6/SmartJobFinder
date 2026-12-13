package com.jobfinder.match;

import com.jobfinder.company.Company;
import com.jobfinder.job.Job;
import com.jobfinder.job.JobTech;
import com.jobfinder.job.RequirementLevel;
import com.jobfinder.profile.UserProfile;
import com.jobfinder.profile.UserSkill;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pure unit tests, no Spring context: {@link FitScorer} and {@link TextOverlapScorer} are plain deterministic
 * code (D1) with no external dependency, so they're tested the same way.
 */
class FitScorerTest {

    private final TextOverlapScorer overlapScorer = new TextOverlapScorer();
    private final FitScorer scorer = new FitScorer(overlapScorer);
    private final TextOverlapScorer.Corpus emptyCorpus = overlapScorer.buildCorpus(List.of());

    @Test
    void perfectMatchScoresHighAndClassifiesEverySkillAsMatched() {
        Job job = job(3, 5, "Java", "Kafka");
        List<JobTech> skills = List.of(required(job, "Java"), required(job, "Kafka"));
        UserProfile user = user(new BigDecimal("5"));
        List<UserSkill> userSkills = List.of(skill("Java", (short) 5, null), skill("Kafka", (short) 4, null));

        FitScorer.Result result = scorer.score(job, skills, user, userSkills, List.of(), emptyCorpus);

        assertThat(result.matchedSkills()).containsExactlyInAnyOrder("Java", "Kafka");
        assertThat(result.missingSkills()).isEmpty();
        assertThat(result.recommendation()).isEqualTo(Recommendation.STRONG_FIT);
        assertThat(result.fitScore()).isGreaterThan(BigDecimal.valueOf(75));
    }

    @Test
    void missingRequiredSkillsPullTheScoreDownAndAreListedAsMissing() {
        Job job = job(null, null);
        List<JobTech> skills = List.of(required(job, "Rust"), required(job, "Kubernetes"));
        UserProfile user = user(null);

        FitScorer.Result result = scorer.score(job, skills, user, List.of(), List.of(), emptyCorpus);

        assertThat(result.missingSkills()).containsExactlyInAnyOrder("Rust", "Kubernetes");
        assertThat(result.matchedSkills()).isEmpty();
        assertThat(result.recommendation()).isEqualTo(Recommendation.SKIP);
        assertThat(((Number) result.subscores().get("requiredSkillCoverage")).doubleValue()).isZero();
    }

    @Test
    void unconfirmedOrWeakProficiencyIsPartialNotMatched() {
        Job job = job(null, null);
        List<JobTech> skills = List.of(required(job, "Python"), required(job, "Django"));
        UserProfile user = user(null);
        // Python: present but unconfirmed proficiency. Django: confirmed but weak (2/5).
        List<UserSkill> userSkills = List.of(skill("Python", null, null), skill("Django", (short) 2, null));

        FitScorer.Result result = scorer.score(job, skills, user, userSkills, List.of(), emptyCorpus);

        assertThat(result.partialSkills()).containsExactlyInAnyOrder("Python", "Django");
        assertThat(result.matchedSkills()).isEmpty();
    }

    @Test
    void staleSkillUsageDecaysTheCoverageWeightButNeverBelowPartial() {
        Job job = job(null, null);
        List<JobTech> skills = List.of(required(job, "COBOL"));
        UserProfile user = user(null);
        List<UserSkill> fresh = List.of(skill("COBOL", (short) 5, LocalDate.now().minusYears(1)));
        List<UserSkill> stale = List.of(skill("COBOL", (short) 5, LocalDate.now().minusYears(10)));

        double freshScore = ((Number) scorer.score(job, skills, user, fresh, List.of(), emptyCorpus)
                .subscores().get("requiredSkillCoverage")).doubleValue();
        double staleScore = ((Number) scorer.score(job, skills, user, stale, List.of(), emptyCorpus)
                .subscores().get("requiredSkillCoverage")).doubleValue();

        assertThat(freshScore).isGreaterThan(staleScore);
        assertThat(staleScore).isGreaterThan(0); // still "matched" (proficiency 5), just decayed
    }

    @Test
    void unstatedRequirementsNeverPenalizeTheScore() {
        // A job with no extracted skills and no min_yoe, against a user with no total_yoe: nothing to judge for
        // skill coverage, experience or domain, so those subscores default to 100 rather than 0. Responsibility
        // overlap has no fallback that direction — with no text on either side it's genuinely unknown, so it
        // scores a neutral 50, not a false-positive 100.
        Job job = job(null, null);
        UserProfile user = user(null);

        FitScorer.Result result = scorer.score(job, List.of(), user, List.of(), List.of(), emptyCorpus);

        assertThat(result.subscores()).containsEntry("requiredSkillCoverage", 100.0)
                .containsEntry("experienceMatch", 100.0)
                .containsEntry("domainMatch", 100.0)
                .containsEntry("preferredSkillCoverage", 100.0)
                .containsEntry("responsibilityOverlap", 50.0);
    }

    @Test
    void experienceScoreDropsWithTheGapButNeverBelowZero() {
        Job seniorRole = job(10, null);
        UserProfile junior = user(new BigDecimal("2"));

        FitScorer.Result result = scorer.score(seniorRole, List.of(), junior, List.of(), List.of(), emptyCorpus);

        assertThat(((Number) result.subscores().get("experienceMatch")).doubleValue()).isEqualTo(0.0);
    }

    @Test
    void userWithinTheStatedRangeScoresAPerfectExperienceMatch() {
        Job midRole = job(3, 5);
        UserProfile midUser = user(new BigDecimal("4"));

        FitScorer.Result result = scorer.score(midRole, List.of(), midUser, List.of(), List.of(), emptyCorpus);

        assertThat(((Number) result.subscores().get("experienceMatch")).doubleValue()).isEqualTo(100.0);
    }

    @Test
    void userBelowTheStatedRangeIsPenalizedEvenWhenWithinOneYearOfTheMinimum() {
        Job midRole = job(3, 5);
        UserProfile juniorUser = user(new BigDecimal("2"));

        FitScorer.Result result = scorer.score(midRole, List.of(), juniorUser, List.of(), List.of(), emptyCorpus);

        assertThat(((Number) result.subscores().get("experienceMatch")).doubleValue()).isEqualTo(75.0);
    }

    @Test
    void userAboveTheStatedMaximumIsPenalizedTooNotJustTheMinimum() {
        Job midRole = job(3, 5);
        UserProfile seniorUser = user(new BigDecimal("8"));

        FitScorer.Result result = scorer.score(midRole, List.of(), seniorUser, List.of(), List.of(), emptyCorpus);

        assertThat(((Number) result.subscores().get("experienceMatch")).doubleValue()).isEqualTo(25.0);
    }

    @Test
    void responsibilityOverlapRewardsSharedVocabulary() {
        Job job = job(null, null);
        job.setResponsibilities(List.of("Build and operate a distributed event-driven pipeline"));
        UserProfile user = user(null);
        TextOverlapScorer.Corpus corpus = overlapScorer.buildCorpus(
                List.of("Build and operate a distributed event-driven pipeline", "Design marketing landing pages"));

        List<String> relevantBullets = List.of("Built a distributed event-driven pipeline processing 1M events/day");
        List<String> irrelevantBullets = List.of("Designed marketing landing pages for a retail brand");

        double relevantScore = ((Number) scorer.score(job, List.of(), user, List.of(), relevantBullets, corpus)
                .subscores().get("responsibilityOverlap")).doubleValue();
        double irrelevantScore = ((Number) scorer.score(job, List.of(), user, List.of(), irrelevantBullets, corpus)
                .subscores().get("responsibilityOverlap")).doubleValue();

        assertThat(relevantScore).isGreaterThan(irrelevantScore);
    }

    // --- helpers -------------------------------------------------------------------------------------------

    private static Job job(Integer minYoe, Integer maxYoe, String... ignored) {
        Job job = new Job();
        job.setCompany(new Company());
        job.getCompany().setId(1L);
        job.setTitle("Test Role");
        job.setJdRaw("n/a");
        job.setJdHash("n/a");
        if (minYoe != null) job.setMinYoe(minYoe.shortValue());
        if (maxYoe != null) job.setMaxYoe(maxYoe.shortValue());
        return job;
    }

    private static JobTech required(Job job, String skill) {
        JobTech tech = new JobTech();
        tech.setJob(job);
        tech.setSkill(skill);
        tech.setRequirement(RequirementLevel.REQUIRED);
        return tech;
    }

    private static UserProfile user(BigDecimal totalYoe) {
        UserProfile user = new UserProfile();
        user.setId(1L);
        user.setName("Test User");
        user.setEmail("test@example.com");
        user.setTotalYoe(totalYoe);
        return user;
    }

    private static UserSkill skill(String name, Short proficiency, LocalDate lastUsedAt) {
        UserSkill skill = new UserSkill();
        skill.setSkill(name);
        skill.setProficiency(proficiency);
        skill.setLastUsedAt(lastUsedAt);
        return skill;
    }
}
