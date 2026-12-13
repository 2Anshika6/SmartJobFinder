package com.jobfinder.application;

import com.jayway.jsonpath.JsonPath;
import com.jobfinder.TestcontainersConfiguration;
import com.jobfinder.auth.JwtService;
import com.jobfinder.company.Company;
import com.jobfinder.company.CompanyRepository;
import com.jobfinder.job.Job;
import com.jobfinder.job.JobRepository;
import com.jobfinder.job.JdHasher;
import com.jobfinder.profile.ProfileTestSupport;
import com.jobfinder.profile.UserProfileRepository;
import com.jobfinder.resume.ClaimGuardStatus;
import com.jobfinder.resume.ResumeMaster;
import com.jobfinder.resume.ResumeMasterRepository;
import com.jobfinder.resume.ResumeVariant;
import com.jobfinder.resume.ResumeVariantRepository;
import com.jobfinder.resume.ResumeTailorRequested;
import com.jobfinder.resume.ResumeTailorService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static com.jobfinder.auth.AuthTestSupport.authAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Phase 11 support: the Applications kanban board's API. Tracking only — nothing here ever submits anything. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ApplicationApiTest {

    @Autowired MockMvc mvc;
    @Autowired CompanyRepository companies;
    @Autowired JobRepository jobs;
    @Autowired UserProfileRepository profiles;
    @Autowired JwtService jwt;
    @Autowired ResumeMasterRepository masters;
    @Autowired ResumeVariantRepository variants;
    @Autowired ResumeTailorService tailoring;

    @Test
    void privateVariantRequiresOwnerAndApplicationJob() throws Exception {
        var owner = ProfileTestSupport.create(profiles, "Variant Owner");
        var other = ProfileTestSupport.create(profiles, "Other User");
        long jobId = job();
        long otherJobId = job();
        var master = new ResumeMaster();
        master.setUser(owner);
        master.setS3Bucket("test-resumes");
        master.setS3Key("private/master.docx");
        master.setFilename("master.docx");
        master.setContentSha256("0".repeat(64));
        master.setParsedJson(java.util.Map.of());
        master = masters.saveAndFlush(master);
        var variant = new ResumeVariant();
        variant.setMaster(master);
        variant.setJob(jobs.getReferenceById(jobId));
        variant.setClaimGuardStatus(ClaimGuardStatus.PENDING);
        variant.setModel("test");
        variant.setPromptVersion("1");
        long variantId = variants.saveAndFlush(variant).getId();

        mvc.perform(get("/api/resume/variants/{id}", variantId).with(authAs(jwt, owner.getId())))
                .andExpect(status().isOk());
        mvc.perform(get("/api/resume/variants/{id}", variantId).with(authAs(jwt, other.getId())))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/resume/variants/{id}/download", variantId).with(authAs(jwt, other.getId())))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/resume/variants/{id}/download", variantId).with(authAs(jwt, owner.getId())))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/resume/variants/{id}/ats-scan", variantId).with(authAs(jwt, other.getId())))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/resume/variants/{id}/ats-scan", variantId).with(authAs(jwt, owner.getId())))
                .andExpect(status().isBadRequest());
        String body = """
                {"status":"SAVED","variantId":%d}
                """.formatted(variantId);
        mvc.perform(put("/api/jobs/{id}/application", jobId).with(authAs(jwt, other.getId()))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNotFound());
        mvc.perform(put("/api/jobs/{id}/application", otherJobId).with(authAs(jwt, owner.getId()))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNotFound());
        mvc.perform(put("/api/jobs/{id}/application", jobId).with(authAs(jwt, owner.getId()))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.variantId").value(variantId));

        var event = new ResumeTailorRequested(variantId, jobId, owner.getId());
        tailoring.failTailoring(event);
        tailoring.processTailoring(variantId, jobId, owner.getId());
        tailoring.failTailoring(event);
        mvc.perform(get("/api/resume/variants/{id}", variantId).with(authAs(jwt, owner.getId())))
                .andExpect(jsonPath("$.claimGuardStatus").value("FAILED"))
                .andExpect(jsonPath("$.downloadable").value(false));
    }

    @Test
    void upsertIsIdempotentByJobAndSetsAppliedAtOnlyOnceEnteringApplied() throws Exception {
        long jobId = job();
        Long userId = ProfileTestSupport.create(profiles, "Application Test User").getId();

        mvc.perform(put("/api/jobs/{jobId}/application", jobId).with(authAs(jwt, userId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"SAVED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SAVED"))
                .andExpect(jsonPath("$.appliedAt").doesNotExist());

        String applied = mvc.perform(put("/api/jobs/{jobId}/application", jobId).with(authAs(jwt, userId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"APPLIED\", \"notes\": \"Referred by a friend\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPLIED"))
                .andExpect(jsonPath("$.notes").value("Referred by a friend"))
                .andReturn().getResponse().getContentAsString();
        String firstAppliedAt = JsonPath.read(applied, "$.appliedAt");
        assertThat(firstAppliedAt).isNotNull();

        // Moving to INTERVIEWING (still "applied or later") must not reset appliedAt.
        String interviewing = mvc.perform(put("/api/jobs/{jobId}/application", jobId).with(authAs(jwt, userId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"INTERVIEWING\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INTERVIEWING"))
                .andReturn().getResponse().getContentAsString();
        // Compared as instants, not raw strings: a Postgres round trip rounds to microsecond precision, so the
        // pre-persist (nanosecond) and post-persist (microsecond) string forms of the *same* instant can differ.
        java.time.Instant firstInstant = java.time.Instant.parse(firstAppliedAt);
        java.time.Instant secondInstant = java.time.Instant.parse((String) JsonPath.read(interviewing, "$.appliedAt"));
        assertThat(java.time.Duration.between(firstInstant, secondInstant).abs())
                .isLessThan(java.time.Duration.ofMillis(1));

        mvc.perform(get("/api/jobs/{jobId}/application", jobId).with(authAs(jwt, userId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INTERVIEWING"));

        mvc.perform(get("/api/applications").with(authAs(jwt, userId)).param("status", "INTERVIEWING"))
                .andExpect(jsonPath("$[?(@.jobId == %d)]".formatted(jobId)).exists());
    }

    @Test
    void unknownJobIs404() throws Exception {
        Long userId = ProfileTestSupport.create(profiles, "Application Test User 2").getId();
        mvc.perform(put("/api/jobs/{jobId}/application", 999_999_999L).with(authAs(jwt, userId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"SAVED\"}"))
                .andExpect(status().isNotFound());
    }

    @Autowired com.jobfinder.pipeline.PipelineRunRepository runs;
    @Autowired com.jobfinder.pipeline.PipelineRunRecovery recovery;
    @Autowired com.jobfinder.match.JobMatchRepository matches;

    @Test
    void summariesExcludeHistoricalScoresAndClosedJobs() throws Exception {
        var user = ProfileTestSupport.create(profiles, "Scoring User");
        var open = jobs.findById(job()).orElseThrow();
        var closed = jobs.findById(job()).orElseThrow();
        closed.setOpen(false);
        jobs.saveAndFlush(closed);
        score(user, open, "v0", "historical");
        score(user, open, com.jobfinder.match.FitScorer.VERSION, "current");
        score(user, closed, com.jobfinder.match.FitScorer.VERSION, "closed");
        mvc.perform(get("/api/matches").with(authAs(jwt, user.getId())))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].jobId").value(open.getId()));
        mvc.perform(get("/api/skill-gap").with(authAs(jwt, user.getId())))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].skill").value("current"));
    }

    private void score(com.jobfinder.profile.UserProfile user, Job job, String version, String missingSkill) {
        var match = new com.jobfinder.match.JobMatch();
        match.setUser(user);
        match.setJob(job);
        match.setScorerVersion(version);
        match.setFitScore(java.math.BigDecimal.TEN);
        match.setRecommendation(com.jobfinder.match.Recommendation.SKIP);
        match.setMissingSkills(java.util.List.of(missingSkill));
        matches.saveAndFlush(match);
    }

    @Test
    void recoversExpiredRunsAndLeavesFreshRunsActive() {
        var expired = new com.jobfinder.pipeline.PipelineRun();
        expired.setKind("SCRAPE");
        expired.setHeartbeatAt(java.time.Instant.now().minus(java.time.Duration.ofHours(3)));
        expired = runs.saveAndFlush(expired);
        var fresh = new com.jobfinder.pipeline.PipelineRun();
        fresh.setKind("SCRAPE");
        fresh = runs.saveAndFlush(fresh);
        recovery.failAbandoned();
        assertThat(runs.findById(expired.getId()).orElseThrow().getStatus().name()).isEqualTo("FAILED");
        assertThat(runs.findById(fresh.getId()).orElseThrow().getStatus().name()).isEqualTo("RUNNING");
    }

    private long job() {
        String tag = UUID.randomUUID().toString();
        Company company = new Company();
        company.setName("Application Test Co " + tag);
        company = companies.saveAndFlush(company);
        Job job = new Job();
        job.setCompany(company);
        job.setTitle("Engineer");
        String jd = "JD " + tag;
        job.setJdRaw(jd);
        job.setJdHash(JdHasher.hash(jd));
        return jobs.saveAndFlush(job).getId();
    }
}
