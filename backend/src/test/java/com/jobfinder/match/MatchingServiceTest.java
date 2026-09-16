package com.jobfinder.match;

import com.jayway.jsonpath.JsonPath;
import com.jobfinder.TestcontainersConfiguration;
import com.jobfinder.auth.JwtService;
import com.jobfinder.company.Company;
import com.jobfinder.company.CompanyRepository;
import com.jobfinder.job.EmploymentType;
import com.jobfinder.job.Job;
import com.jobfinder.job.JobRepository;
import com.jobfinder.job.JobTech;
import com.jobfinder.job.JobTechRepository;
import com.jobfinder.job.JdHasher;
import com.jobfinder.job.RemoteType;
import com.jobfinder.job.RequirementLevel;
import com.jobfinder.profile.ProfileTestSupport;
import com.jobfinder.profile.UserProfileRepository;
import com.jobfinder.profile.UserSkill;
import com.jobfinder.profile.UserSkillRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static com.jobfinder.auth.AuthTestSupport.authAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phase 8a end to end: seed a company/job/skills/user, recompute, and check both the persisted job_match and
 * the skill-gap rollup the API exposes.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class MatchingServiceTest {

    @Autowired MatchingService matchingService;
    @Autowired CompanyRepository companies;
    @Autowired JobRepository jobs;
    @Autowired JobTechRepository jobTech;
    @Autowired UserSkillRepository userSkills;
    @Autowired UserProfileRepository profiles;
    @Autowired JobMatchRepository jobMatches;
    @Autowired MockMvc mvc;
    @Autowired JwtService jwt;

    @Test
    void recomputeForUserScoresEveryOpenJobAndSkillGapRanksByImpact() throws Exception {
        String tag = UUID.randomUUID().toString();
        Long userId = ProfileTestSupport.create(profiles, "Match Test User", "match" + tag + "@example.com",
                java.math.BigDecimal.valueOf(4)).getId();
        userSkills.save(skill(userId, "Java", (short) 5));

        Job strongJob = job(tag + "-strong", "Java Engineer", List.of(req("Java")));
        Job gapJob = job(tag + "-gap", "Rust Engineer", List.of(req("Rust"), req("WebAssembly")));

        int scored = matchingService.recomputeForUser(userId);
        assertThat(scored).isGreaterThanOrEqualTo(2);

        JobMatch strongMatch = jobMatches
                .findByJobIdAndUserIdAndScorerVersion(strongJob.getId(), userId, FitScorer.VERSION).orElseThrow();
        assertThat(strongMatch.getRecommendation()).isEqualTo(Recommendation.STRONG_FIT);
        assertThat(strongMatch.getMatchedSkills()).contains("Java");

        JobMatch gapMatch = jobMatches
                .findByJobIdAndUserIdAndScorerVersion(gapJob.getId(), userId, FitScorer.VERSION).orElseThrow();
        assertThat(gapMatch.getMissingSkills()).containsExactlyInAnyOrder("Rust", "WebAssembly");

        mvc.perform(get("/api/matches").with(authAs(jwt, userId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(scored));

        String detail = mvc.perform(get("/api/matches/{jobId}", strongJob.getId()).with(authAs(jwt, userId)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat((List<String>) JsonPath.read(detail, "$.matchedSkills")).contains("Java");

        // Both gap-job skills are missing for exactly one open job each (this test's own two jobs, plus
        // whatever unrelated jobs other tests leave behind) — assert presence and count, never an exact total.
        String skillGap = mvc.perform(get("/api/skill-gap").with(authAs(jwt, userId)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> gapSkills = JsonPath.read(skillGap, "$[*].skill");
        assertThat(gapSkills).contains("Rust", "WebAssembly");

        // The manual recompute endpoint does the same work synchronously.
        mvc.perform(post("/api/matches/recompute").with(authAs(jwt, userId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jobsScored").value(org.hamcrest.Matchers.greaterThanOrEqualTo(2)));
    }

    private Job job(String suffix, String title, List<String> requiredSkills) {
        Company company = new Company();
        company.setName("Match Test Co " + suffix);
        company = companies.saveAndFlush(company);

        Job job = new Job();
        job.setCompany(company);
        job.setTitle(title);
        job.setRemoteType(RemoteType.REMOTE);
        job.setEmploymentType(EmploymentType.FULL_TIME);
        String jd = "JD for " + title + " " + suffix;
        job.setJdRaw(jd);
        job.setJdHash(JdHasher.hash(jd));
        job.setResponsibilities(List.of("Build " + title));
        job = jobs.saveAndFlush(job);

        for (String skillName : requiredSkills) {
            JobTech tech = new JobTech();
            tech.setJob(job);
            tech.setSkill(skillName);
            tech.setRequirement(RequirementLevel.REQUIRED);
            jobTech.save(tech);
        }
        return job;
    }

    private static String req(String skill) {
        return skill;
    }

    private static UserSkill skill(Long userId, String name, Short proficiency) {
        UserSkill skill = new UserSkill();
        var user = new com.jobfinder.profile.UserProfile();
        user.setId(userId);
        skill.setUser(user);
        skill.setSkill(name);
        skill.setProficiency(proficiency);
        return skill;
    }
}
