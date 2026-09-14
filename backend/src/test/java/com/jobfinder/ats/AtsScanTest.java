package com.jobfinder.ats;

import com.jobfinder.S3TestConfiguration;
import com.jobfinder.TestcontainersConfiguration;
import com.jobfinder.company.Company;
import com.jobfinder.company.CompanyRepository;
import com.jobfinder.job.Job;
import com.jobfinder.job.JobRepository;
import com.jobfinder.job.JobTech;
import com.jobfinder.job.JobTechRepository;
import com.jobfinder.job.JdHasher;
import com.jobfinder.job.RequirementLevel;
import com.jobfinder.profile.ProfileDtos.UpsertProfileRequest;
import com.jobfinder.profile.UserProfileService;
import com.jobfinder.resume.ResumeService;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 8b end to end: upload a resume (through the real Phase 7 path, so parsedJson is shaped exactly as
 * production stores it), scan it against a job, and check the persisted ats_scan row.
 */
@SpringBootTest
@Import({TestcontainersConfiguration.class, S3TestConfiguration.class})
class AtsScanTest {

    static final HttpServer SERVER;

    static {
        try {
            SERVER = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        SERVER.createContext("/resume/parse", AtsScanTest::handleParse);
        SERVER.start();
    }

    @DynamicPropertySource
    static void aiServiceUrl(DynamicPropertyRegistry registry) {
        registry.add("jobfit.ai-service.base-url", () -> "http://127.0.0.1:" + SERVER.getAddress().getPort());
    }

    @AfterAll
    static void stopServer() {
        SERVER.stop(0);
    }

    @Autowired UserProfileService profileService;
    @Autowired ResumeService resumeService;
    @Autowired CompanyRepository companies;
    @Autowired JobRepository jobs;
    @Autowired JobTechRepository jobTech;
    @Autowired AtsScanService scanService;

    @Test
    void scansTheUploadedMasterResumeAgainstAJob() throws Exception {
        String tag = UUID.randomUUID().toString();
        Long userId = profileService.upsert(new UpsertProfileRequest("Ats Test User",
                "ats" + tag + "@example.com", null, null, null)).id();
        var file = new MockMultipartFile("file", "resume.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                ("resume bytes " + tag).getBytes(StandardCharsets.UTF_8));
        resumeService.upload(userId, file);

        Company company = new Company();
        company.setName("Ats Test Co " + tag);
        company = companies.saveAndFlush(company);
        Job job = new Job();
        job.setCompany(company);
        job.setTitle("Backend Engineer");
        String jd = "JD " + tag;
        job.setJdRaw(jd);
        job.setJdHash(JdHasher.hash(jd));
        job = jobs.saveAndFlush(job);
        JobTech required = new JobTech();
        required.setJob(job);
        required.setSkill("Java"); // present in the canned resume parse below
        required.setRequirement(RequirementLevel.REQUIRED);
        jobTech.save(required);
        JobTech missing = new JobTech();
        missing.setJob(job);
        missing.setSkill("Rust"); // not in the canned resume parse
        missing.setRequirement(RequirementLevel.REQUIRED);
        jobTech.save(missing);

        AtsScanDtos.ScanView scan = scanService.scanMasterBefore(job.getId(), userId);

        assertThat(scan.resumeRef()).isEqualTo(ResumeRef.MASTER);
        assertThat(scan.phase()).isEqualTo(ScanPhase.BEFORE);
        assertThat(scan.missingKeywords()).containsExactly("Rust");
        assertThat(scanService.history(job.getId())).extracting(AtsScanDtos.ScanView::id).contains(scan.id());
    }

    private static void handleParse(HttpExchange ex) throws IOException {
        try (var in = ex.getRequestBody()) {
            in.readAllBytes();
        }
        String body = """
                {"contact": {"email": "ats@example.com"}, "estimatedTotalYoe": 5,
                 "sections": {"Contact": "ats@example.com", "Summary": "...", "Skills": "Java",
                              "Experience": "...", "Education": "..."},
                 "bullets": ["Built backend services in Java"],
                 "skills": [{"skill": "Java", "category": "LANGUAGE", "evidenceSpan": "Java"}],
                 "rawText": "Backend Engineer with Java experience. Built backend services in Java. ats@example.com"}
                """;
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
        ex.close();
    }
}
