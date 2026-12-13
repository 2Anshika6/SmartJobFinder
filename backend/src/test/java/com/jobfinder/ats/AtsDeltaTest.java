package com.jobfinder.ats;

import com.jobfinder.S3TestConfiguration;
import com.jobfinder.TestcontainersConfiguration;
import com.jobfinder.ats.AtsScanDtos.AtsDeltaView;
import com.jobfinder.ats.AtsScanDtos.ScanView;
import com.jobfinder.company.Company;
import com.jobfinder.company.CompanyRepository;
import com.jobfinder.job.Job;
import com.jobfinder.job.JobRepository;
import com.jobfinder.job.JobTech;
import com.jobfinder.job.JobTechRepository;
import com.jobfinder.job.JdHasher;
import com.jobfinder.job.RequirementLevel;
import com.jobfinder.profile.ProfileTestSupport;
import com.jobfinder.profile.UserProfileRepository;
import com.jobfinder.resume.ResumeDtos.ResumeVariantView;
import com.jobfinder.resume.ResumeService;
import com.jobfinder.resume.ResumeTailorService;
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
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Phase 10: BEFORE (master) and AFTER (a PASSED tailored variant, re-parsed fresh from its S3 file) scans of
 * the same job produce a delta. The AFTER-scan resume parse deliberately returns text with the job's required
 * skill present (which the BEFORE fake omits), so the delta score should improve — the number tailoring exists
 * to produce.
 */
@SpringBootTest
@Import({TestcontainersConfiguration.class, S3TestConfiguration.class})
class AtsDeltaTest {

    static final HttpServer SERVER;
    static final AtomicInteger PARSE_CALLS = new AtomicInteger();

    static {
        try {
            SERVER = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        SERVER.createContext("/resume/parse", AtsDeltaTest::handleParse);
        SERVER.createContext("/resume/tailor", AtsDeltaTest::handleTailor);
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

    @Autowired UserProfileRepository profiles;
    @Autowired ResumeService resumeService;
    @Autowired ResumeTailorService tailorService;
    @Autowired CompanyRepository companies;
    @Autowired JobRepository jobs;
    @Autowired JobTechRepository jobTech;
    @Autowired AtsScanService scanService;
    @Autowired AtsScanRepository scans;

    @Test
    void tailoringImprovesTheAtsScoreAndTheDeltaReflectsIt() throws Exception {
        String tag = UUID.randomUUID().toString();
        long userId = ProfileTestSupport.create(profiles, "Delta Test User", "delta" + tag + "@example.com").getId();
        var file = new MockMultipartFile("file", "resume.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                ("resume bytes " + tag).getBytes(StandardCharsets.UTF_8));
        resumeService.upload(userId, file);

        Company company = new Company();
        company.setName("Delta Test Co " + tag);
        company = companies.saveAndFlush(company);
        Job job = new Job();
        job.setCompany(company);
        job.setTitle("Kubernetes Engineer");
        String jd = "JD " + tag;
        job.setJdRaw(jd);
        job.setJdHash(JdHasher.hash(jd));
        job = jobs.saveAndFlush(job);
        JobTech required = new JobTech();
        required.setJob(job);
        required.setSkill("Kubernetes");
        required.setRequirement(RequirementLevel.REQUIRED);
        jobTech.save(required);

        ScanView before = scanService.scanMasterBefore(job.getId(), userId);

        ResumeVariantView requested = tailorService.requestTailoring(job.getId(), userId);
        tailorService.processTailoring(requested.id(), job.getId(), userId);
        ScanView after = scanService.scanVariantAfter(requested.id(), userId);

        resumeService.upload(userId, new MockMultipartFile("file", "new-resume.docx", file.getContentType(),
                ("new resume " + tag).getBytes(StandardCharsets.UTF_8)));
        ScanView unrelatedBefore = scanService.scanMasterBefore(job.getId(), userId);
        assertThat(scans.findById(unrelatedBefore.id()).orElseThrow().getMasterId())
                .isNotEqualTo(scans.findById(before.id()).orElseThrow().getMasterId());

        AtsDeltaView delta = scanService.delta(job.getId(), userId);
        assertThat(delta.beforeScore()).isEqualByComparingTo(before.totalScore());
        assertThat(delta.afterScore()).isEqualByComparingTo(after.totalScore());
        assertThat(delta.delta()).isPositive();
        assertThat(delta.beforeMissingKeywords()).contains("Kubernetes");
        assertThat(delta.afterMissingKeywords()).doesNotContain("Kubernetes");
    }

    @Test
    void refusesToCompareScansFromDifferentScorerVersions() throws Exception {
        String tag = UUID.randomUUID().toString();
        long userId = ProfileTestSupport.create(profiles, "Mismatch Test User", "mismatch" + tag + "@example.com").getId();
        var file = new MockMultipartFile("file", "resume.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                ("resume bytes " + tag).getBytes(StandardCharsets.UTF_8));
        resumeService.upload(userId, file);

        Company company = new Company();
        company.setName("Mismatch Test Co " + tag);
        company = companies.saveAndFlush(company);
        Job job = new Job();
        job.setCompany(company);
        job.setTitle("Engineer");
        String jd = "JD " + tag;
        job.setJdRaw(jd);
        job.setJdHash(JdHasher.hash(jd));
        job = jobs.saveAndFlush(job);

        ScanView before = scanService.scanMasterBefore(job.getId(), userId);
        AtsScan beforeEntity = scans.findById(before.id()).orElseThrow();
        beforeEntity.setScorerVersion("v0-old");
        scans.save(beforeEntity);

        ResumeVariantView requested = tailorService.requestTailoring(job.getId(), userId);
        tailorService.processTailoring(requested.id(), job.getId(), userId);
        scanService.scanVariantAfter(requested.id(), userId);

        Long jobId = job.getId();
        assertThatThrownBy(() -> scanService.delta(jobId, userId)).isInstanceOf(IllegalArgumentException.class);
    }

    private static void handleParse(HttpExchange ex) throws IOException {
        try (var in = ex.getRequestBody()) {
            in.readAllBytes();
        }
        // Every second call (the tailored-variant re-parse) includes "Kubernetes"; the first (master upload)
        // never does, so BEFORE always reports it missing and AFTER never does.
        boolean isVariantParse = PARSE_CALLS.incrementAndGet() % 2 == 0;
        String rawText = isVariantParse
                ? "Built and operated services on Kubernetes."
                : "Built and operated backend services.";
        String skills = isVariantParse
                ? "[{\"skill\": \"Kubernetes\", \"category\": \"TOOL\", \"evidenceSpan\": \"Kubernetes\"}]"
                : "[]";
        String body = """
                {"contact": {"email": "x@example.com"}, "estimatedTotalYoe": 5,
                 "sections": {"Contact": "x@example.com", "Summary": "s", "Skills": "s", "Experience": "e",
                              "Education": "ed"},
                 "bullets": ["%s"], "skills": %s, "rawText": "%s"}
                """.formatted(rawText, skills, rawText);
        respond(ex, body);
    }

    private static void handleTailor(HttpExchange ex) throws IOException {
        try (var in = ex.getRequestBody()) {
            in.readAllBytes();
        }
        String docxBase64 = Base64.getEncoder().encodeToString("fake tailored docx".getBytes(StandardCharsets.UTF_8));
        String body = """
                {"edits": [{"section": "Experience", "original": "Built and operated backend services.",
                            "revised": "Built and operated services on Kubernetes.", "rationale": "Match the JD.",
                            "keywordsAdded": ["Kubernetes"]}],
                 "claimGuardStatus": "PASSED", "violations": [], "model": "claude-opus-5", "promptVersion": 1,
                 "tailoredDocxBase64": "%s"}
                """.formatted(docxBase64);
        respond(ex, body);
    }

    private static void respond(HttpExchange ex, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
        ex.close();
    }
}
