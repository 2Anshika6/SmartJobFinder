package com.jobfinder.job;

import com.jayway.jsonpath.JsonPath;
import com.jobfinder.TestcontainersConfiguration;
import com.jobfinder.auth.JwtService;
import com.jobfinder.company.Company;
import com.jobfinder.company.CompanyRepository;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import com.jobfinder.profile.ProfileTestSupport;
import com.jobfinder.profile.UserProfileRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.jobfinder.auth.AuthTestSupport.authAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Preview parses a page and manual creation durably queues its extraction, even during provider downtime. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class JobUrlImportTest {

    static final HttpServer SERVER;
    static final AtomicBoolean EXTRACTION_DOWN = new AtomicBoolean();

    static {
        try {
            SERVER = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        SERVER.createContext("/posting", JobUrlImportTest::handlePosting);
        SERVER.createContext("/extract", JobUrlImportTest::handleExtract);
        SERVER.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("jobfit.portal.allow-private-addresses", () -> "true");
        registry.add("jobfit.portal.site-requests-per-second", () -> "1000");
        registry.add("jobfit.ai-service.base-url", () -> "http://127.0.0.1:" + SERVER.getAddress().getPort());
    }

    @AfterAll
    static void stopServer() {
        SERVER.stop(0);
    }

    @Autowired MockMvc mvc;
    @Autowired CompanyRepository companies;
    @Autowired JwtService jwt;
    @Autowired com.jobfinder.extract.JdExtractionService extraction;
    @Autowired com.jobfinder.events.EventParser events;
    @Autowired org.springframework.jdbc.core.simple.JdbcClient jdbc;

    @Autowired UserProfileRepository operatorProfiles;
    private Long operatorId;

    @org.junit.jupiter.api.BeforeEach
    void createCatalogOperator() {
        operatorId = ProfileTestSupport.operatorId(operatorProfiles);
    }

    @Test
    void fetchPreviewExtractsTitleAndText() throws Exception {
        String url = "http://127.0.0.1:" + SERVER.getAddress().getPort() + "/posting";
        mvc.perform(post("/api/jobs/fetch-preview").with(authAs(jwt, operatorId)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\": \"%s\"}".formatted(url)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Senior Backend Engineer"))
                .andExpect(jsonPath("$.jdRaw").value(org.hamcrest.Matchers.containsString("Kafka")));
    }

    @Test
    void creatingAJobFromAFetchedPreviewCanRetryExtractionAfterAnOutage() throws Exception {
        Company company = new Company();
        company.setName("Url Import Test Co " + UUID.randomUUID());
        company = companies.saveAndFlush(company);

        String url = "http://127.0.0.1:" + SERVER.getAddress().getPort() + "/posting";
        String preview = mvc.perform(post("/api/jobs/fetch-preview").with(authAs(jwt, operatorId))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"url\": \"%s\"}".formatted(url)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String title = JsonPath.read(preview, "$.title");
        String jdRaw = JsonPath.read(preview, "$.jdRaw");

        String created = mvc.perform(post("/api/jobs").with(authAs(jwt, operatorId)).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"companyId": %d, "title": "%s", "jdRaw": %s}
                                """.formatted(company.getId(), title, com.fasterxml.jackson.databind.json.JsonMapper
                                .builder().build().writeValueAsString(jdRaw))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        Integer jobId = JsonPath.read(created, "$.summary.id");
        String payload = jdbc.sql("""
                SELECT payload_json::text FROM outbox WHERE topic = 'jobs.normalized' AND event_key = :key
                """).param("key", jobId.toString()).query(String.class).single();
        var event = events.parse(payload, com.jobfinder.job.pipeline.JobNormalized.TYPE,
                com.jobfinder.job.pipeline.JobNormalized.class);
        EXTRACTION_DOWN.set(true);
        try {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> extraction.extract(event))
                    .isInstanceOf(org.springframework.web.client.HttpServerErrorException.class);
        } finally {
            EXTRACTION_DOWN.set(false);
        }
        assertThat(jdbc.sql("SELECT jd_extraction_mode FROM job WHERE id = :id")
                .param("id", jobId).query(String.class).single()).isEqualTo("PENDING");
        extraction.extract(event);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/jobs/{id}", jobId)
                        .with(authAs(jwt, operatorId)))
                .andExpect(jsonPath("$.skills").isNotEmpty());
    }

    private static void handlePosting(HttpExchange ex) throws IOException {
        String body = """
                <html><head><title>Senior Backend Engineer - Example Co | Careers</title></head>
                <body><h1>Senior Backend Engineer</h1><p>We need Kafka and PostgreSQL experience.</p></body></html>
                """;
        respond(ex, "text/html", body);
    }

    private static void handleExtract(HttpExchange ex) throws IOException {
        try (var in = ex.getRequestBody()) {
            in.readAllBytes();
        }
        if (EXTRACTION_DOWN.get()) {
            ex.sendResponseHeaders(503, -1);
            ex.close();
            return;
        }
        // "Kafka" must be verbatim in the JD text sent to /extract for the claim guard to keep it.
        String body = """
                {"minYoe": null, "maxYoe": null, "llmUsed": false, "promptVersion": 1, "responsibilities": [],
                 "skills": [{"skill": "Kafka", "category": "TOOL", "requirement": "REQUIRED", "confidence": 1.0,
                             "evidenceSpan": "Kafka", "source": "TAXONOMY"}]}
                """;
        respond(ex, "application/json", body);
    }

    private static void respond(HttpExchange ex, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", contentType);
        ex.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
        ex.close();
    }
}
