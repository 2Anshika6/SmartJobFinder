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

import static com.jobfinder.auth.AuthTestSupport.authAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** "Paste a job link": fetch-preview extracts a title and plain-text JD from an arbitrary page (no ATS vendor,
 *  no career source involved), and creating the job from that preview triggers the same synchronous skill
 *  extraction JobController.addJob always does for a manual add. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class JobUrlImportTest {

    static final HttpServer SERVER;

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
        // JobController.addJob's synchronous extraction call needs somewhere to reach.
        registry.add("jobfit.ai-service.base-url", () -> "http://127.0.0.1:" + SERVER.getAddress().getPort());
    }

    @AfterAll
    static void stopServer() {
        SERVER.stop(0);
    }

    @Autowired MockMvc mvc;
    @Autowired CompanyRepository companies;
    @Autowired JwtService jwt;

    @Test
    void fetchPreviewExtractsTitleAndText() throws Exception {
        String url = "http://127.0.0.1:" + SERVER.getAddress().getPort() + "/posting";
        mvc.perform(post("/api/jobs/fetch-preview").with(authAs(jwt, 1L)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\": \"%s\"}".formatted(url)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Senior Backend Engineer"))
                .andExpect(jsonPath("$.jdRaw").value(org.hamcrest.Matchers.containsString("Kafka")));
    }

    @Test
    void creatingAJobFromAFetchedPreviewExtractsSkillsImmediately() throws Exception {
        Company company = new Company();
        company.setName("Url Import Test Co " + UUID.randomUUID());
        company = companies.saveAndFlush(company);

        String url = "http://127.0.0.1:" + SERVER.getAddress().getPort() + "/posting";
        String preview = mvc.perform(post("/api/jobs/fetch-preview").with(authAs(jwt, 1L))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"url\": \"%s\"}".formatted(url)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String title = JsonPath.read(preview, "$.title");
        String jdRaw = JsonPath.read(preview, "$.jdRaw");

        String created = mvc.perform(post("/api/jobs").with(authAs(jwt, 1L)).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"companyId": %d, "title": "%s", "jdRaw": %s}
                                """.formatted(company.getId(), title, com.fasterxml.jackson.databind.json.JsonMapper
                                .builder().build().writeValueAsString(jdRaw))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        // Manually-added jobs skip the scrape pipeline entirely (no jobs.discovered event) — extraction only
        // happens because JobController.addJob calls it synchronously. This is the payoff of that call.
        assertThat((java.util.List<?>) JsonPath.read(created, "$.skills")).isNotEmpty();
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
