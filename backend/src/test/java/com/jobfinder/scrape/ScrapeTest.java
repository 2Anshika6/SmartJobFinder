package com.jobfinder.scrape;

import com.jobfinder.TestcontainersConfiguration;
import com.jobfinder.company.AtsVendor;
import com.jobfinder.company.CareerSource;
import com.jobfinder.company.CareerSourceRepository;
import com.jobfinder.company.Company;
import com.jobfinder.company.CompanyRepository;
import com.jobfinder.company.ReviewStatus;
import com.jobfinder.company.ScrapeStrategy;
import com.jobfinder.pipeline.PipelineRun;
import com.jobfinder.pipeline.PipelineRunRepository;
import com.jobfinder.pipeline.PipelineRunStatus;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Phase 4b acceptance: each vendor adapter is exercised against a local fake shaped like the real API, its
 * postings reach the {@code job} table through the full outbox -> Kafka -> normalizer pipeline, and one vendor
 * failing doesn't stop the others in the same run.
 */
@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=true",
        // Other test classes leave approved boards in the shared database after their fake servers stop.
        // CircuitBreakerTest verifies production thresholds separately.
        "resilience4j.circuitbreaker.configs.default.minimum-number-of-calls=1000",
        "resilience4j.circuitbreaker.configs.default.sliding-window-size=1000"
})
@Import(TestcontainersConfiguration.class)
class ScrapeTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(60);
    static final HttpServer SERVER;
    static final AtomicInteger WORKDAY_PAGE_CALLS = new AtomicInteger();
    static final AtomicReference<String> BOARD = new AtomicReference<>();

    static {
        try {
            SERVER = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        SERVER.createContext("/", ScrapeTest::handle);
        SERVER.start();
    }

    @DynamicPropertySource
    static void portalProperties(DynamicPropertyRegistry registry) {
        registry.add("jobfit.portal.allow-private-addresses", () -> "true");
        registry.add("jobfit.portal.api-requests-per-second", () -> "1000");
        registry.add("jobfit.portal.site-requests-per-second", () -> "1000");
    }

    @AfterAll
    static void stopServer() {
        SERVER.stop(0);
    }

    @Autowired JobScrapeService scrapeService;
    @Autowired CompanyRepository companies;
    @Autowired CareerSourceRepository sources;
    @Autowired PipelineRunRepository runs;
    @Autowired JdbcClient jdbc;

    private static String base() {
        return "http://127.0.0.1:" + SERVER.getAddress().getPort();
    }

    @Test
    void fetchesEveryVendorAndSurvivesOneFailing() {
        Company gh = approvedSource("GH Test Co " + UUID.randomUUID(), AtsVendor.GREENHOUSE,
                base() + "/gh/v1/boards/ghtest/jobs?content=true");
        Company lever = approvedSource("Lever Test Co " + UUID.randomUUID(), AtsVendor.LEVER,
                base() + "/lever/v0/postings/levertest?mode=json");
        Company ashby = approvedSource("Ashby Test Co " + UUID.randomUUID(), AtsVendor.ASHBY,
                base() + "/ashby/posting-api/job-board/ashbytest");
        Company sr = approvedSource("SR Test Co " + UUID.randomUUID(), AtsVendor.SMARTRECRUITERS,
                base() + "/sr/v1/companies/srtest/postings");
        Company workday = approvedSourceWithToken("Workday Test Co " + UUID.randomUUID(), AtsVendor.WORKDAY,
                base() + "/wday/cxs/wdtest/Careers/jobs", "wdtest/wd1/Careers");
        Company broken = approvedSource("Broken Co " + UUID.randomUUID(), AtsVendor.GREENHOUSE,
                base() + "/gh/v1/boards/doesnotexist/jobs?content=true");

        long runId = runSynchronously();

        assertThat(jobTitle(gh.getId())).isEqualTo("Backend Engineer");
        assertThat(jobJdRaw(gh.getId())).contains("Build things").doesNotContain("<p>");
        assertThat(jobTitle(lever.getId())).isEqualTo("Platform Engineer");
        assertThat(jobTitle(ashby.getId())).isEqualTo("Data Engineer");
        assertThat(jobTitle(sr.getId())).isEqualTo("Site Reliability Engineer");
        assertThat(jobJdRaw(sr.getId())).contains("Own the on-call rotation");
        assertThat(jobTitle(workday.getId())).isEqualTo("Cloud Engineer");
        assertThat(jobJdRaw(workday.getId())).contains("Workday role description");
        assertThat(WORKDAY_PAGE_CALLS.get()).isGreaterThanOrEqualTo(1);

        assertThat(sources.findByCompanyId(gh.getId())).singleElement()
                .satisfies(s -> assertThat(s.getLastOkAt()).isNotNull());
        // A 404 on an already-approved source is a genuine fetch failure (Phase 12: this is exactly the signal
        // the per-vendor circuit breaker needs), unlike during portal *resolution* where a 404 just means "try
        // the next slug".
        assertThat(sources.findByCompanyId(broken.getId())).singleElement()
                .satisfies(s -> assertThat(s.getConsecutiveFailures()).isEqualTo(1));

        // A scrape run reads every APPROVED source system-wide, so another test class's leftover sources may be
        // in scope too; only assert what our own six companies guarantee, never an exact global count. The run
        // is still SUCCEEDED-or-PARTIAL depending on whether some other test's leftover source also failed.
        PipelineRun run = runs.findById(runId).orElseThrow();
        assertThat(run.getStatus()).isIn(PipelineRunStatus.SUCCEEDED, PipelineRunStatus.PARTIAL);
        assertThat(((Number) run.getStatsJson().get("failed")).intValue()).isGreaterThanOrEqualTo(1);
        assertThat(((Number) run.getStatsJson().get("ok")).intValue()).isGreaterThanOrEqualTo(5);
        assertThat(((Number) run.getStatsJson().get("jobsFound")).intValue()).isGreaterThanOrEqualTo(5);
    }

    @Test
    void completeSnapshotsKeepPostingIdentityAndCloseMissingJobs() {
        Company company = approvedSource("Identity Test " + UUID.randomUUID(), AtsVendor.GREENHOUSE, base() + "/identity");
        BOARD.set("""
                {"jobs":[{"id":"first","title":"First Engineer","content":"Same JD"},
                         {"id":"second","title":"Second Engineer","content":"Same JD"}]}
                """);
        runSynchronously();
        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(postingIds(company.getId())).hasSize(2));
        long first = jdbc.sql("SELECT id FROM job WHERE company_id = ? AND external_id = 'first'")
                .param(company.getId()).query(Long.class).single();
        BOARD.set("""
                {"jobs":[{"id":"first","title":"Updated Engineer","content":"Revised JD"}]}
                """);
        runSynchronously();
        await().atMost(TIMEOUT).untilAsserted(() -> {
            assertThat(postingIds(company.getId())).containsExactly(first);
            assertThat(jdbc.sql("SELECT jd_raw FROM job WHERE id = ?").param(first).query(String.class).single())
                    .isEqualTo("Revised JD");
        });
        BOARD.set("{}");
        runSynchronously();
        assertThat(postingIds(company.getId())).containsExactly(first);
    }

    private List<Long> postingIds(long companyId) {
        return jdbc.sql("SELECT id FROM job WHERE company_id = ? AND is_open ORDER BY id")
                .param(companyId).query(Long.class).list();
    }

    // --- helpers -------------------------------------------------------------------------------------------

    private long runSynchronously() {
        PipelineRun run = new PipelineRun();
        run.setKind(JobScrapeService.RUN_KIND);
        long id = runs.save(run).getId();
        scrapeService.scrapeAll(id);
        return id;
    }

    private Company approvedSource(String name, AtsVendor vendor, String apiEndpoint) {
        return approvedSourceWithToken(name, vendor, apiEndpoint, "token-" + UUID.randomUUID());
    }

    private Company approvedSourceWithToken(String name, AtsVendor vendor, String apiEndpoint, String token) {
        Company company = new Company();
        company.setName(name);
        company = companies.saveAndFlush(company);

        CareerSource source = new CareerSource();
        source.setCompany(company);
        source.setAtsVendor(vendor);
        source.setBoardToken(token);
        source.setPortalUrl("https://example.invalid/" + token);
        source.setApiEndpoint(apiEndpoint);
        source.setScrapeStrategy(vendor == AtsVendor.WORKDAY ? ScrapeStrategy.JSON_POST : ScrapeStrategy.API);
        source.setReviewStatus(ReviewStatus.APPROVED);
        sources.saveAndFlush(source);
        return company;
    }

    private String jobTitle(long companyId) {
        return await().atMost(TIMEOUT).until(
                () -> jdbc.sql("SELECT title FROM job WHERE company_id = ?").param(companyId).query(String.class)
                        .optional(),
                java.util.Optional::isPresent).orElseThrow();
    }

    private String jobJdRaw(long companyId) {
        return jdbc.sql("SELECT jd_raw FROM job WHERE company_id = ?").param(companyId).query(String.class).single();
    }

    /** Fake vendor endpoints, shaped like the real ones. Anything not listed is a 404. */
    private static void handle(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        String method = ex.getRequestMethod();
        switch (path) {
            case "/identity" -> respond(ex, 200, BOARD.get());
            case "/gh/v1/boards/ghtest/jobs" -> respond(ex, 200, """
                    {"jobs": [{"id": "gh-1", "title": "Backend Engineer", "location": {"name": "Remote"},
                               "absolute_url": "https://boards.greenhouse.io/ghtest/jobs/1",
                               "content": "<p>Build things with <b>Java</b></p>", "updated_at": "2026-01-01T00:00:00Z"}]}
                    """);
            case "/lever/v0/postings/levertest" -> respond(ex, 200, """
                    [{"id": "lever-1", "text": "Platform Engineer",
                      "categories": {"location": "Bengaluru", "commitment": "Full-time"},
                      "workplaceType": "hybrid", "hostedUrl": "https://jobs.lever.co/levertest/1",
                      "createdAt": 1700000000000, "descriptionPlain": "Own the platform.", "lists": []}]
                    """);
            case "/ashby/posting-api/job-board/ashbytest" -> respond(ex, 200, """
                    {"jobs": [{"id": "ashby-1", "title": "Data Engineer", "location": "Remote - India",
                               "employmentType": "FullTime", "isListed": true, "isRemote": true,
                               "jobUrl": "https://jobs.ashbyhq.com/ashbytest/1",
                               "publishedAt": "2026-01-01T00:00:00.000Z", "descriptionPlain": "Own the pipelines."}]}
                    """);
            case "/sr/v1/companies/srtest/postings" -> respond(ex, 200, """
                    {"totalFound": 1, "content": [{"id": "sr-1", "name": "Site Reliability Engineer",
                        "releasedDate": "2026-01-01", "location": {"city": "Remote", "remote": true},
                        "typeOfEmployment": {"label": "Full-time"}}]}
                    """);
            case "/sr/v1/companies/srtest/postings/sr-1" -> respond(ex, 200, """
                    {"jobAd": {"sections": {"jobDescription": {"title": "Description",
                        "text": "Own the on-call rotation."}}}}
                    """);
            case "/gh/v1/boards/doesnotexist/jobs" -> respond(ex, 404, "{\"error\": \"not found\"}");
            case "/wday/cxs/wdtest/Careers/jobs" -> {
                if (!"POST".equals(method)) {
                    respond(ex, 405, "{}");
                    break;
                }
                WORKDAY_PAGE_CALLS.incrementAndGet();
                respond(ex, 200, """
                        {"total": 1, "jobPostings": [{"title": "Cloud Engineer",
                            "externalPath": "/job/Bengaluru/Cloud-Engineer_R123", "locationsText": "Bengaluru",
                            "bulletFields": ["R123"]}]}
                        """);
            }
            case "/wday/cxs/wdtest/Careers/job/Bengaluru/Cloud-Engineer_R123" -> respond(ex, 200, """
                    {"jobPostingInfo": {"title": "Cloud Engineer", "jobReqId": "R123", "location": "Bengaluru",
                        "externalUrl": "https://wdtest.wd1.myworkdayjobs.com/Careers/job/Bengaluru/Cloud-Engineer_R123",
                        "jobDescription": "<p>Workday role description.</p>"}}
                    """);
            default -> respond(ex, 404, "{\"ok\": false}");
        }
    }

    private static void respond(HttpExchange ex, int status, String body) throws IOException {
        if ("POST".equals(ex.getRequestMethod()) && ex.getRequestBody() != null) {
            try (InputStream in = ex.getRequestBody()) {
                in.readAllBytes();
            }
        }
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
        ex.close();
    }
}
