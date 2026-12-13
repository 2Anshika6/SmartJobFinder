package com.jobfinder.resume;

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
import com.jobfinder.profile.ProfileTestSupport;
import com.jobfinder.profile.UserProfileRepository;
import com.jobfinder.resume.ResumeDtos.ResumeVariantView;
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
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 9 end to end against a local fake of the ai-service's /resume/parse and /resume/tailor endpoints: a
 * PASSED verdict produces a downloadable S3-backed variant, a REJECTED one never does. The claim-guard verdict
 * itself is the ai-service's decision (proven in ai-service/tests/test_tailor.py); this only checks that Java
 * persists whichever verdict it's given faithfully.
 */
@SpringBootTest
@Import({TestcontainersConfiguration.class, S3TestConfiguration.class})
class ResumeTailorTest {

    static final HttpServer SERVER;
    static final AtomicReference<String> TAILOR_RESPONSE = new AtomicReference<>();

    static {
        try {
            SERVER = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        SERVER.createContext("/resume/parse", ResumeTailorTest::handleParse);
        SERVER.createContext("/resume/tailor", ResumeTailorTest::handleTailor);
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
    @Autowired CompanyRepository companies;
    @Autowired JobRepository jobs;
    @Autowired JobTechRepository jobTech;
    @Autowired ResumeTailorService tailorService;

    @Test
    void passedClaimGuardProducesADownloadableS3BackedVariant() throws Exception {
        TAILOR_RESPONSE.set("""
                {"edits": [{"section": "Experience", "original": "Built things.", "revised": "Built things on Kubernetes.",
                            "rationale": "Match the JD.", "keywordsAdded": ["Kubernetes"]}],
                 "claimGuardStatus": "PASSED", "violations": [], "model": "claude-opus-5", "promptVersion": 1,
                 "tailoredDocxBase64": "%s"}
                """.formatted(java.util.Base64.getEncoder().encodeToString("fake docx bytes".getBytes(StandardCharsets.UTF_8))));

        long userId = userWithResume();
        Job job = job("Kubernetes Engineer");
        requiredSkill(job, "Kubernetes");

        ResumeVariantView requested = tailorService.requestTailoring(job.getId(), userId);
        assertThat(requested.claimGuardStatus()).isEqualTo(ClaimGuardStatus.PENDING);

        tailorService.processTailoring(requested.id(), job.getId(), userId);

        ResumeVariantView done = tailorService.get(requested.id(), userId).orElseThrow();
        assertThat(done.claimGuardStatus()).isEqualTo(ClaimGuardStatus.PASSED);
        assertThat(done.downloadable()).isTrue();
        assertThat(done.diffJson()).containsKey("edits");
        assertThat(tailorService.download(done.id(), userId)).contains("X-Amz-Signature", "response-content-disposition");
        tailorService.processTailoring(requested.id(), job.getId(), userId);
        assertThat(tailorService.get(requested.id(), userId).orElseThrow()).isEqualTo(done);
    }

    @Test
    void rejectsActivePdfAndAllowsReusingAnOlderWordResume() throws Exception {
        long userId = ProfileTestSupport.create(profiles, "PDF Owner").getId();
        var word = new MockMultipartFile("file", "resume.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8));
        var original = resumeService.upload(userId, word);
        var pdf = resumeService.upload(userId, new MockMultipartFile("file", "resume.pdf", "application/pdf",
                UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8)));
        assertThat(pdf.supportsTailoring()).isFalse();
        Job job = job("PDF Workflow Engineer");
        org.assertj.core.api.Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> tailorService.requestTailoring(job.getId(), userId)).withMessageContaining(".docx");

        var restored = resumeService.upload(userId, word);
        assertThat(restored.id()).isEqualTo(original.id());
        assertThat(restored.supportsTailoring()).isTrue();
        assertThat(resumeService.latest(userId).orElseThrow().id()).isEqualTo(original.id());
        assertThat(tailorService.requestTailoring(job.getId(), userId).masterId()).isEqualTo(original.id());
    }

    @Test
    void rejectedClaimGuardNeverProducesAFile() throws Exception {
        TAILOR_RESPONSE.set("""
                {"edits": [{"section": "Experience", "original": "Built things.", "revised": "Built a Rust service.",
                            "rationale": "x", "keywordsAdded": ["Rust"]}],
                 "claimGuardStatus": "REJECTED", "violations": ["rust"], "model": "claude-opus-5", "promptVersion": 1,
                 "tailoredDocxBase64": null}
                """);

        long userId = userWithResume();
        Job job = job("Rust Engineer");
        requiredSkill(job, "Rust");

        ResumeVariantView requested = tailorService.requestTailoring(job.getId(), userId);
        tailorService.processTailoring(requested.id(), job.getId(), userId);

        ResumeVariantView done = tailorService.get(requested.id(), userId).orElseThrow();
        assertThat(done.claimGuardStatus()).isEqualTo(ClaimGuardStatus.REJECTED);
        assertThat(done.downloadable()).isFalse();
    }

    private long userWithResume() throws Exception {
        String tag = UUID.randomUUID().toString();
        long userId = ProfileTestSupport.create(profiles, "Tailor Test User", "tailor" + tag + "@example.com").getId();
        var file = new MockMultipartFile("file", "resume.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                ("resume bytes " + tag).getBytes(StandardCharsets.UTF_8));
        resumeService.upload(userId, file);
        return userId;
    }

    private Job job(String title) {
        String tag = UUID.randomUUID().toString();
        Company company = new Company();
        company.setName("Tailor Test Co " + tag);
        company = companies.saveAndFlush(company);
        Job job = new Job();
        job.setCompany(company);
        job.setTitle(title);
        String jd = "JD " + tag;
        job.setJdRaw(jd);
        job.setJdHash(JdHasher.hash(jd));
        return jobs.saveAndFlush(job);
    }

    private void requiredSkill(Job job, String skill) {
        JobTech tech = new JobTech();
        tech.setJob(job);
        tech.setSkill(skill);
        tech.setRequirement(RequirementLevel.REQUIRED);
        jobTech.save(tech);
    }

    private static void handleParse(HttpExchange ex) throws IOException {
        try (var in = ex.getRequestBody()) {
            in.readAllBytes();
        }
        String body = """
                {"contact": {}, "sections": {"Skills": "Java"}, "bullets": ["Built things."],
                 "skills": [{"skill": "Java", "category": "LANGUAGE", "evidenceSpan": "Java"}],
                 "rawText": "Built things."}
                """;
        respond(ex, body);
    }

    private static void handleTailor(HttpExchange ex) throws IOException {
        try (var in = ex.getRequestBody()) {
            in.readAllBytes();
        }
        respond(ex, TAILOR_RESPONSE.get());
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
