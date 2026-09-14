package com.jobfinder.ats;

import com.jobfinder.company.Company;
import com.jobfinder.job.Job;
import com.jobfinder.job.JobTech;
import com.jobfinder.job.RequirementLevel;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Pure unit tests, no Spring context — {@link AtsScorer} is deterministic code with no external dependency. */
class AtsScorerTest {

    private final AtsScorer scorer = new AtsScorer();

    @Test
    void wellFormedResumeMatchingTheJdScoresHigh() {
        Job job = job("Senior Backend Engineer", (short) 3);
        List<JobTech> skills = List.of(required("Java"), required("Kafka"), preferred("Kubernetes"));
        AtsScorer.Input input = new AtsScorer.Input(
                "Jane Doe\njane@example.com\nSenior Backend Engineer with Java and Kafka experience.",
                Map.of("Contact", "jane@example.com", "Summary", "...", "Skills", "Java, Kafka",
                        "Experience", "...", "Education", "..."),
                List.of("Built a Kafka pipeline", "Owned the Java backend"),
                List.of("Java", "Kafka", "Kubernetes"),
                5,
                job, skills);

        AtsScorer.Result result = scorer.score(input);

        assertThat(result.missingKeywords()).isEmpty();
        assertThat(result.totalScore().doubleValue()).isGreaterThan(85);
        assertThat(result.subscores().get("hardSkillCoverage")).isEqualTo(100.0);
        assertThat(result.subscores().get("titleAlignment")).isEqualTo(100.0);
    }

    @Test
    void missingSkillsAreListedAndPullHardSkillCoverageDown() {
        Job job = job("Data Engineer", null);
        List<JobTech> skills = List.of(required("Spark"), required("Airflow"));
        AtsScorer.Input input = new AtsScorer.Input("Some resume text about something else entirely, long enough.",
                Map.of(), List.of(), List.of(), null, job, skills);

        AtsScorer.Result result = scorer.score(input);

        assertThat(result.missingKeywords()).containsExactly("Airflow", "Spark"); // alphabetical
        assertThat(result.subscores().get("hardSkillCoverage")).isEqualTo(0.0);
    }

    @Test
    void shortOrSectionlessTextIsFlaggedAsAParseabilityProblem() {
        Job job = job("Engineer", null);
        AtsScorer.Input input = new AtsScorer.Input("Too short.", Map.of(), List.of(), List.of(), null, job, List.of());

        AtsScorer.Result result = scorer.score(input);

        assertThat(result.warnings()).anyMatch(w -> w.contains("very short"));
        assertThat(((Number) result.subscores().get("parseability")).doubleValue()).isLessThan(100);
    }

    @Test
    void missingContactAndBulletsAreFlaggedAsFormattingProblems() {
        Job job = job("Engineer", null);
        AtsScorer.Input input = new AtsScorer.Input("A resume with no bullets and no detected contact section.",
                Map.of(), List.of(), List.of(), null, job, List.of());

        AtsScorer.Result result = scorer.score(input);

        assertThat(result.warnings()).anyMatch(w -> w.toLowerCase().contains("bullet"));
        assertThat(result.warnings()).anyMatch(w -> w.toLowerCase().contains("contact"));
    }

    @Test
    void experienceGapReducesTheScoreButUnstatedExperienceIsNeverPenalized() {
        Job seniorRole = job("Engineer", (short) 8);
        AtsScorer.Input withGap = new AtsScorer.Input("text long enough to not trip parseability at two hundred",
                Map.of(), List.of(), List.of(), 2, seniorRole, List.of());
        AtsScorer.Input withoutData = new AtsScorer.Input("text long enough to not trip parseability at two hundred",
                Map.of(), List.of(), List.of(), null, seniorRole, List.of());

        assertThat(((Number) scorer.score(withGap).subscores().get("experienceMatch")).doubleValue()).isLessThan(100);
        assertThat(((Number) scorer.score(withoutData).subscores().get("experienceMatch")).doubleValue()).isEqualTo(100.0);
    }

    @Test
    void scoringTheSameInputTwiceProducesTheIdenticalScore() {
        Job job = job("Platform Engineer", (short) 4);
        List<JobTech> skills = List.of(required("Go"), preferred("Terraform"));
        AtsScorer.Input input = new AtsScorer.Input(
                "Platform Engineer building infra in Go with Terraform automation across many teams reliably.",
                Map.of("Skills", "Go, Terraform", "Experience", "...", "Contact", "a@b.com"),
                List.of("Automated infra with Terraform"), List.of("Go", "Terraform"), 4, job, skills);

        AtsScorer.Result first = scorer.score(input);
        AtsScorer.Result second = scorer.score(input);

        assertThat(first.totalScore()).isEqualByComparingTo(second.totalScore());
        assertThat(first.subscores()).isEqualTo(second.subscores());
    }

    private static Job job(String title, Short minYoe) {
        Job job = new Job();
        Company company = new Company();
        company.setId(1L);
        job.setCompany(company);
        job.setTitle(title);
        job.setJdRaw("n/a");
        job.setJdHash("n/a");
        job.setMinYoe(minYoe);
        return job;
    }

    private static JobTech required(String skill) {
        JobTech tech = new JobTech();
        tech.setSkill(skill);
        tech.setRequirement(RequirementLevel.REQUIRED);
        return tech;
    }

    private static JobTech preferred(String skill) {
        JobTech tech = new JobTech();
        tech.setSkill(skill);
        tech.setRequirement(RequirementLevel.PREFERRED);
        return tech;
    }
}
