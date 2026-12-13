package com.jobfinder.ingest;

import com.jobfinder.TestcontainersConfiguration;
import com.jobfinder.auth.JwtService;
import com.jobfinder.company.CompanyRepository;
import com.jobfinder.pipeline.PipelineRunRepository;
import com.jobfinder.pipeline.PipelineRunStatus;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import com.jobfinder.profile.ProfileTestSupport;
import com.jobfinder.profile.UserProfileRepository;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static com.jobfinder.auth.AuthTestSupport.authAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class TrackerIngestApiTest {

    static Path trackerDir;
    static Path configuredTracker;

    @DynamicPropertySource
    static void trackerPath(DynamicPropertyRegistry registry) throws IOException {
        trackerDir = Files.createTempDirectory("tracker-test");
        configuredTracker = new TrackerWorkbookFixture()
                .company("Atlassian", "Tier 3", "https://www.google.com/search?q=Atlassian%20careers%20page")
                .company("Razorpay", "Tier 2", "https://www.google.com/search?q=Razorpay%20careers%20page")
                .company("Chargebee", "Tier 4", "https://www.google.com/search?q=Chargebee%20careers%20page")
                .writeTo(trackerDir.resolve("tracker.xlsx"));
        registry.add("jobfit.tracker.path", configuredTracker::toString);
    }

    @Autowired MockMvc mvc;
    @Autowired CompanyRepository companies;
    @Autowired PipelineRunRepository runs;
    @Autowired JwtService jwt;

    @Autowired UserProfileRepository operatorProfiles;
    private Long operatorId;

    @org.junit.jupiter.api.BeforeEach
    void createCatalogOperator() {
        operatorId = ProfileTestSupport.operatorId(operatorProfiles);
    }

    @Test
    @Order(1)
    void firstImportCreatesEveryCompany() throws Exception {
        mvc.perform(post("/api/ingest/tracker").with(authAs(jwt, operatorId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rowsRead").value(3))
                .andExpect(jsonPath("$.created").value(3))
                .andExpect(jsonPath("$.updated").value(0));

        assertThat(companies.findByNameIgnoreCase("razorpay")).get()
                .satisfies(c -> {
                    assertThat(c.getTrackerCareersUrl()).contains("Razorpay%20careers");
                    assertThat(c.getSourceRow()).isEqualTo(7);
                });
    }

    @Test
    @Order(2)
    void secondImportOfTheSameFileIsANoOp() throws Exception {
        mvc.perform(post("/api/ingest/tracker").with(authAs(jwt, operatorId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(0))
                .andExpect(jsonPath("$.updated").value(0))
                .andExpect(jsonPath("$.unchanged").value(3));

        assertThat(companies.findByNameIgnoreCase("Postman")).isEmpty();
        assertThat(runs.findTop20ByOrderByStartedAtDesc().get(0).getStatus()).isEqualTo(PipelineRunStatus.SUCCEEDED);
    }

    @Test
    @Order(3)
    void uploadedTrackerUpdatesOnlyWhatChanged() throws Exception {
        byte[] edited = Files.readAllBytes(new TrackerWorkbookFixture()
                .company("Atlassian", "Tier 3", "https://www.google.com/search?q=Atlassian%20careers%20page")
                .company("RAZORPAY", "Tier 1", "https://www.google.com/search?q=Razorpay%20careers%20page")
                .company("Chargebee", "Tier 4", "https://www.google.com/search?q=Chargebee%20careers%20page")
                .company("Postman", "Tier 2", null)
                .writeTo(trackerDir.resolve("edited.xlsx")));

        mvc.perform(multipart("/api/ingest/tracker").file(new MockMultipartFile("file", "tracker.xlsx",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", edited))
                        .with(authAs(jwt, operatorId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(1))
                .andExpect(jsonPath("$.updated").value(1))
                .andExpect(jsonPath("$.unchanged").value(2));

        assertThat(companies.findByNameIgnoreCase("postman")).isPresent();
        assertThat(companies.findByNameIgnoreCase("razorpay")).get().extracting(c -> c.getTier()).isEqualTo("Tier 1");
    }

    @Test
    @Order(4)
    void garbageUploadIs400AndRecordedAsFailedRun() throws Exception {
        mvc.perform(multipart("/api/ingest/tracker")
                        .file(new MockMultipartFile("file", "tracker.xlsx", "application/octet-stream", "nope".getBytes()))
                        .with(authAs(jwt, operatorId)))
                .andExpect(status().isBadRequest());

        assertThat(runs.findTop20ByOrderByStartedAtDesc().get(0).getStatus()).isEqualTo(PipelineRunStatus.FAILED);
    }
}
