package com.jobfinder.application;

import com.jayway.jsonpath.JsonPath;
import com.jobfinder.TestcontainersConfiguration;
import com.jobfinder.company.Company;
import com.jobfinder.company.CompanyRepository;
import com.jobfinder.job.Job;
import com.jobfinder.job.JobRepository;
import com.jobfinder.job.JdHasher;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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

    @Test
    void upsertIsIdempotentByJobAndSetsAppliedAtOnlyOnceEnteringApplied() throws Exception {
        long jobId = job();

        mvc.perform(put("/api/jobs/{jobId}/application", jobId).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"SAVED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SAVED"))
                .andExpect(jsonPath("$.appliedAt").doesNotExist());

        String applied = mvc.perform(put("/api/jobs/{jobId}/application", jobId).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"APPLIED\", \"notes\": \"Referred by a friend\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPLIED"))
                .andExpect(jsonPath("$.notes").value("Referred by a friend"))
                .andReturn().getResponse().getContentAsString();
        String firstAppliedAt = JsonPath.read(applied, "$.appliedAt");
        assertThat(firstAppliedAt).isNotNull();

        // Moving to INTERVIEWING (still "applied or later") must not reset appliedAt.
        String interviewing = mvc.perform(put("/api/jobs/{jobId}/application", jobId).contentType(MediaType.APPLICATION_JSON)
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

        mvc.perform(get("/api/jobs/{jobId}/application", jobId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INTERVIEWING"));

        mvc.perform(get("/api/applications").param("status", "INTERVIEWING"))
                .andExpect(jsonPath("$[?(@.jobId == %d)]".formatted(jobId)).exists());
    }

    @Test
    void unknownJobIs404() throws Exception {
        mvc.perform(put("/api/jobs/{jobId}/application", 999_999_999L).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"SAVED\"}"))
                .andExpect(status().isNotFound());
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
