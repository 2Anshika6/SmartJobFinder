package com.jobfinder.portal;

import com.jobfinder.TestcontainersConfiguration;
import com.jobfinder.auth.JwtService;
import com.jobfinder.company.AtsVendor;
import com.jobfinder.company.CareerSource;
import com.jobfinder.company.CareerSourceRepository;
import com.jobfinder.company.Company;
import com.jobfinder.company.CompanyRepository;
import com.jobfinder.company.Confidence;
import com.jobfinder.company.ReviewStatus;
import com.jobfinder.company.ScrapeStrategy;
import com.jobfinder.pipeline.PipelineRun;
import com.jobfinder.pipeline.PipelineRunRepository;
import com.jobfinder.pipeline.PipelineRunStatus;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static com.jobfinder.auth.AuthTestSupport.authAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Resolution against a local fake of the vendor APIs and company websites. Nothing leaves the machine; private
 * addresses are allowed only because the fake lives on 127.0.0.1.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class PortalResolutionTest {

    static final HttpServer SERVER;
    static final Map<String, AtomicInteger> HITS = new ConcurrentHashMap<>();

    static {
        try {
            SERVER = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        SERVER.createContext("/", PortalResolutionTest::handle);
        SERVER.start();
    }

    @DynamicPropertySource
    static void portalProperties(DynamicPropertyRegistry registry) {
        String base = "http://127.0.0.1:" + SERVER.getAddress().getPort();
        registry.add("jobfit.portal.greenhouse-api", () -> base + "/gh");
        registry.add("jobfit.portal.lever-api", () -> base + "/lever");
        registry.add("jobfit.portal.ashby-api", () -> base + "/ashby");
        registry.add("jobfit.portal.smartrecruiters-api", () -> base + "/sr");
        registry.add("jobfit.portal.careers-url-templates[0]", () -> base + "/site/{slug}/careers");
        registry.add("jobfit.portal.allow-private-addresses", () -> "true");
        registry.add("jobfit.portal.api-requests-per-second", () -> "1000");
        registry.add("jobfit.portal.site-requests-per-second", () -> "1000");
    }

    @AfterAll
    static void stopServer() {
        SERVER.stop(0);
    }

    @Autowired PortalResolutionService service;
    @Autowired CompanyRepository companies;
    @Autowired CareerSourceRepository sources;
    @Autowired PipelineRunRepository runs;
    @Autowired StringRedisTemplate redis;
    @Autowired MockMvc mvc;
    @Autowired JwtService jwt;

    @BeforeEach
    void seedCompanies() {
        for (String name : NAMES) {
            if (companies.findByNameIgnoreCase(name).isEmpty()) {
                Company c = new Company();
                c.setName(name);
                companies.save(c);
            }
        }
    }

    static final List<String> NAMES =
            List.of("Acme Robotics", "Betaworks", "Gammaflow", "Delta Hiring", "Blocked Co", "Nowhere Inc");

    @Autowired UserProfileRepository operatorProfiles;
    private Long operatorId;

    @org.junit.jupiter.api.BeforeEach
    void createCatalogOperator() {
        operatorId = ProfileTestSupport.operatorId(operatorProfiles);
    }

    @Test
    @Order(1)
    void resolvesEachKindOfEvidenceAndNeverApprovesOnItsOwn() throws Exception {
        long runId = runSynchronously(false);

        assertThat(only("Acme Robotics")).singleElement().satisfies(s -> {
            assertThat(s.getAtsVendor()).isEqualTo(AtsVendor.GREENHOUSE);
            assertThat(s.getBoardToken()).isEqualTo("acmerobotics");
            assertThat(s.getConfidence()).isEqualTo(Confidence.HIGH); // board name matches, jobs open
            assertThat(s.getPortalUrl()).isEqualTo("https://job-boards.greenhouse.io/acmerobotics");
            assertThat(s.getApiEndpoint()).startsWith("https://boards-api.greenhouse.io/v1/boards/acmerobotics/jobs");
        });

        assertThat(only("Betaworks")).singleElement().satisfies(s -> {
            assertThat(s.getAtsVendor()).isEqualTo(AtsVendor.LEVER);
            assertThat(s.getConfidence()).isEqualTo(Confidence.MEDIUM); // exists, but Lever can't confirm the name
        });

        assertThat(only("Gammaflow")).singleElement().satisfies(s -> {
            assertThat(s.getAtsVendor()).isEqualTo(AtsVendor.WORKDAY);
            assertThat(s.getBoardToken()).isEqualTo("gammaflow/wd3/GammaCareers");
            assertThat(s.getScrapeStrategy()).isEqualTo(ScrapeStrategy.JSON_POST);
            assertThat(s.getConfidence()).isEqualTo(Confidence.HIGH); // linked from the company's own page
        });

        // Careers page redirects, then links to a Lever board under a slug we would never have guessed.
        assertThat(only("Delta Hiring")).singleElement().satisfies(s -> {
            assertThat(s.getAtsVendor()).isEqualTo(AtsVendor.LEVER);
            assertThat(s.getBoardToken()).isEqualTo("deltahq");
            assertThat(s.getConfidence()).isEqualTo(Confidence.HIGH);
            assertThat(s.getEvidence()).contains("/site/deltahiring/openings");
        });

        // robots.txt disallows this site: the page (which does link a portal) is never requested.
        assertThat(only("Blocked Co")).isEmpty();
        assertThat(HITS.getOrDefault("/site/blocked/careers", new AtomicInteger()).get()).isZero();
        assertThat(only("Nowhere Inc")).isEmpty();

        assertThat(NAMES).flatMap(this::only).allMatch(s -> s.getReviewStatus() == ReviewStatus.PENDING);

        PipelineRun run = runs.findById(runId).orElseThrow();
        assertThat(run.getStatus()).isEqualTo(PipelineRunStatus.SUCCEEDED);
        assertThat(run.getStatsJson()).containsEntry("failed", 0);

        // A second run skips companies that already have candidates, so nothing is duplicated.
        int before = sources.findAll().size();
        runSynchronously(false);
        assertThat(sources.findAll()).hasSize(before);

        mvc.perform(get("/api/career-sources/coverage").with(authAs(jwt, operatorId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.noSource[?(@ == 'Nowhere Inc')]").exists())
                .andExpect(jsonPath("$.noSource[?(@ == 'Acme Robotics')]").doesNotExist());
    }

    @Test
    @Order(2)
    void reviewerApprovesRejectsAndAddsManually() throws Exception {
        runSynchronously(false);
        CareerSource beta = only("Betaworks").get(0);
        CareerSource acme = only("Acme Robotics").get(0);

        mvc.perform(post("/api/career-sources/{id}/approve", acme.getId()).with(authAs(jwt, operatorId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewStatus").value("APPROVED"))
                .andExpect(jsonPath("$.verifiedAt").isNotEmpty());
        mvc.perform(post("/api/career-sources/{id}/reject", beta.getId()).with(authAs(jwt, operatorId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewStatus").value("REJECTED"));

        long nowhereId = companies.findByNameIgnoreCase("Nowhere Inc").orElseThrow().getId();
        mvc.perform(post("/api/career-sources").with(authAs(jwt, operatorId)).contentType(MediaType.APPLICATION_JSON).content("""
                        {"companyId": %d, "atsVendor": "CUSTOM", "portalUrl": "https://careers.nowhere.example",
                         "scrapeStrategy": "MANUAL"}
                        """.formatted(nowhereId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.reviewStatus").value("APPROVED"));

        mvc.perform(post("/api/career-sources").with(authAs(jwt, operatorId)).contentType(MediaType.APPLICATION_JSON).content("""
                        {"companyId": %d, "atsVendor": "CUSTOM", "portalUrl": "javascript:alert(1)",
                         "scrapeStrategy": "MANUAL"}
                        """.formatted(nowhereId)))
                .andExpect(status().isBadRequest());

        mvc.perform(get("/api/career-sources").with(authAs(jwt, operatorId)).param("status", "APPROVED"))
                .andExpect(jsonPath("$[?(@.companyName == 'Acme Robotics')]").exists())
                .andExpect(jsonPath("$[?(@.companyName == 'Betaworks')]").doesNotExist());
    }

    @Test
    @Order(3)
    void onlyOneRunAtATime() throws Exception {
        redis.opsForValue().set(PortalResolutionService.LOCK_KEY, "someone-else", Duration.ofMinutes(1));
        try {
            mvc.perform(post("/api/career-sources/resolve").with(authAs(jwt, operatorId))).andExpect(status().isConflict());
        } finally {
            redis.delete(PortalResolutionService.LOCK_KEY);
        }
    }

    // --- helpers -------------------------------------------------------------------------------------------

    private long runSynchronously(boolean force) {
        PipelineRun run = new PipelineRun();
        run.setKind(PortalResolutionService.RUN_KIND);
        long id = runs.save(run).getId();
        service.resolveAll(id, force);
        return id;
    }

    private List<CareerSource> only(String companyName) {
        long id = companies.findByNameIgnoreCase(companyName).orElseThrow().getId();
        return sources.findByCompanyId(id);
    }

    /** Fake vendor APIs and company sites. Anything not listed is a 404. */
    private static void handle(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        HITS.computeIfAbsent(path, p -> new AtomicInteger()).incrementAndGet();
        switch (path) {
            case "/robots.txt" -> respond(ex, 200, "text/plain", "User-agent: *\nDisallow: /site/blocked\n");
            case "/gh/v1/boards/acmerobotics" -> respond(ex, 200, "application/json", "{\"name\": \"Acme Robotics\"}");
            case "/gh/v1/boards/acmerobotics/jobs" -> respond(ex, 200, "application/json", "{\"jobs\": [{}, {}]}");
            case "/lever/v0/postings/betaworks", "/lever/v0/postings/deltahq" ->
                    respond(ex, 200, "application/json", "[{\"id\": \"1\"}]");
            case "/sr/v1/companies/acmerobotics/postings" ->
                    respond(ex, 200, "application/json", "{\"totalFound\": 0, \"content\": []}");
            case "/site/gammaflow/careers" -> respond(ex, 200, "text/html",
                    "<a href=\"https://gammaflow.wd3.myworkdayjobs.com/en-US/GammaCareers\">Open roles</a>");
            case "/site/deltahiring/careers" -> {
                ex.getResponseHeaders().add("Location", "/site/deltahiring/openings");
                respond(ex, 302, "text/plain", "");
            }
            case "/site/deltahiring/openings" -> respond(ex, 200, "text/html",
                    "<iframe src=\"https://jobs.lever.co/deltahq\"></iframe>");
            case "/site/blocked/careers" -> respond(ex, 200, "text/html",
                    "<a href=\"https://blocked.wd1.myworkdayjobs.com/Careers\">x</a>");
            default -> respond(ex, 404, "application/json", "{\"ok\": false}");
        }
    }

    private static void respond(HttpExchange ex, int status, String type, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", type);
        ex.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            try (OutputStream out = ex.getResponseBody()) {
                out.write(bytes);
            }
        }
        ex.close();
    }
}
