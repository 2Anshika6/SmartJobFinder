package com.jobfinder.resume;

import com.jobfinder.S3TestConfiguration;
import com.jobfinder.TestcontainersConfiguration;
import com.jobfinder.profile.ProfileDtos.SkillView;
import com.jobfinder.profile.ProfileDtos.UpsertProfileRequest;
import com.jobfinder.profile.UserProfileService;
import com.jobfinder.resume.ResumeDtos.ResumeMasterView;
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
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Phase 7: upload a resume, store it in S3 (LocalStack in tests), get it parsed by a local fake of the
 * ai-service, and seed user_skill from the result. Re-uploading identical bytes is a no-op (idempotent on
 * content hash) — proven here by the fake server's hit count never climbing on the second call.
 */
@SpringBootTest
@Import({TestcontainersConfiguration.class, S3TestConfiguration.class})
class ResumeUploadTest {

    static final HttpServer SERVER;
    static final AtomicInteger PARSE_CALLS = new AtomicInteger();

    static {
        try {
            SERVER = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        SERVER.createContext("/resume/parse", ResumeUploadTest::handleParse);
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

    @Autowired ResumeService resumeService;
    @Autowired UserProfileService profileService;

    @Test
    void uploadsParsesSeedsSkillsAndIsIdempotentOnContent() throws Exception {
        Long userId = profileService.upsert(new UpsertProfileRequest("Jane Doe",
                "jane" + UUID.randomUUID() + "@example.com", null, null, null)).id();
        byte[] content = ("A resume, content varies per test run " + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8);
        var file = new MockMultipartFile("file", "resume.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document", content);
        int callsBefore = PARSE_CALLS.get();

        ResumeMasterView first = resumeService.upload(userId, file);
        assertThat(first.filename()).isEqualTo("resume.docx");
        assertThat(first.parsedText()).isEqualTo("Parsed resume text.");
        assertThat(PARSE_CALLS.get()).isEqualTo(callsBefore + 1);

        var skills = profileService.listSkills(userId);
        assertThat(skills).extracting(SkillView::skill).containsExactlyInAnyOrder("Java", "Kafka");
        assertThat(skills).allSatisfy(s -> assertThat(s.proficiency()).isNull()); // never invented

        // Same bytes again: no second S3 upload, no second ai-service call, same master row.
        ResumeMasterView second = resumeService.upload(userId, file);
        assertThat(second.id()).isEqualTo(first.id());
        assertThat(PARSE_CALLS.get()).isEqualTo(callsBefore + 1);
        assertThat(profileService.listSkills(userId)).hasSize(2); // not duplicated
    }

    @Test
    void rejectsUnsupportedFileTypes() {
        Long userId = profileService.upsert(new UpsertProfileRequest("John Roe",
                "john" + UUID.randomUUID() + "@example.com", null, null, null)).id();
        var file = new MockMultipartFile("file", "resume.txt", "text/plain", "hi".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> resumeService.upload(userId, file)).isInstanceOf(IllegalArgumentException.class);
    }

    private static void handleParse(HttpExchange ex) throws IOException {
        PARSE_CALLS.incrementAndGet();
        try (var in = ex.getRequestBody()) {
            in.readAllBytes();
        }
        String body = """
                {"contact": {"email": "jane@example.com", "phone": null, "linkedin": null, "github": null},
                 "sections": {"Skills": "Java, Kafka"},
                 "bullets": ["Built things"],
                 "skills": [
                   {"skill": "Java", "category": "LANGUAGE", "evidenceSpan": "Java"},
                   {"skill": "Kafka", "category": "TOOL", "evidenceSpan": "Kafka"}
                 ],
                 "rawText": "Parsed resume text."}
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
