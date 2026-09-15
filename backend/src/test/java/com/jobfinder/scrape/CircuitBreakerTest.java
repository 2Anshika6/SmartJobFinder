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
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 12: a vendor that's genuinely down trips its circuit breaker (isolated per vendor — a different
 * vendor's sources are unaffected) rather than every source hitting its own slow failure one by one.
 */
@SpringBootTest(properties = {
        // Trips after 2 calls in a 2-call window, both failing — small enough to trigger deterministically
        // inside a single fast test instead of the production default (5 calls / 10-call window).
        "resilience4j.circuitbreaker.configs.default.minimum-number-of-calls=2",
        "resilience4j.circuitbreaker.configs.default.sliding-window-size=2",
        "resilience4j.circuitbreaker.configs.default.wait-duration-in-open-state=1m",
})
@Import(TestcontainersConfiguration.class)
class CircuitBreakerTest {

    static final HttpServer SERVER;
    static final AtomicInteger BROKEN_VENDOR_HITS = new AtomicInteger();

    static {
        try {
            SERVER = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        SERVER.createContext("/", CircuitBreakerTest::handle);
        SERVER.start();
    }

    @DynamicPropertySource
    static void portalProperties(DynamicPropertyRegistry registry) {
        registry.add("jobfit.portal.allow-private-addresses", () -> "true");
        registry.add("jobfit.portal.api-requests-per-second", () -> "1000");
    }

    @AfterAll
    static void stopServer() {
        SERVER.stop(0);
    }

    @Autowired JobScrapeService scrapeService;
    @Autowired CompanyRepository companies;
    @Autowired CareerSourceRepository sources;
    @Autowired PipelineRunRepository runs;
    @Autowired CircuitBreakerRegistry circuitBreakers;

    @Test
    void aDownVendorTripsItsOwnCircuitBreakerWithoutAffectingOtherVendors() {
        // A fresh, never-before-used vendor name for this test's circuit breaker instance — vendor-keyed
        // breakers are shared application-wide, so reusing GREENHOUSE here could inherit state another test
        // already left behind.
        String base = "http://127.0.0.1:" + SERVER.getAddress().getPort();
        for (int i = 0; i < 2; i++) {
            approvedSource("Ashby Broken Co " + i + " " + UUID.randomUUID(), AtsVendor.ASHBY,
                    base + "/ashby/posting-api/job-board/broken-" + i);
        }
        var healthy = approvedSource("Lever Healthy Co " + UUID.randomUUID(), AtsVendor.LEVER,
                base + "/lever/v0/postings/healthy");

        long runId = runSynchronously();

        CircuitBreaker ashbyBreaker = circuitBreakers.circuitBreaker(AtsVendor.ASHBY.name());
        assertThat(ashbyBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);

        // The healthy Lever source scraped fine regardless — the open Ashby breaker never touches it.
        assertThat(sources.findByCompanyId(healthy.getId())).singleElement()
                .satisfies(s -> assertThat(s.getLastOkAt()).isNotNull());

        var run = runs.findById(runId).orElseThrow();
        assertThat(((Number) run.getStatsJson().get("failed")).intValue()).isGreaterThanOrEqualTo(2);
    }

    private long runSynchronously() {
        PipelineRun run = new PipelineRun();
        run.setKind(JobScrapeService.RUN_KIND);
        long id = runs.save(run).getId();
        scrapeService.scrapeAll(id);
        return id;
    }

    private Company approvedSource(String name, AtsVendor vendor, String apiEndpoint) {
        Company company = new Company();
        company.setName(name);
        company = companies.saveAndFlush(company);

        CareerSource source = new CareerSource();
        source.setCompany(company);
        source.setAtsVendor(vendor);
        source.setBoardToken("token-" + UUID.randomUUID());
        source.setPortalUrl("https://example.invalid/" + source.getBoardToken());
        source.setApiEndpoint(apiEndpoint);
        source.setScrapeStrategy(ScrapeStrategy.API);
        source.setReviewStatus(ReviewStatus.APPROVED);
        sources.saveAndFlush(source);
        return company;
    }

    /** Every Ashby path 404s (a genuinely broken board); the one Lever path succeeds. */
    private static void handle(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        if (path.startsWith("/ashby/")) {
            BROKEN_VENDOR_HITS.incrementAndGet();
            respond(ex, 404, "{\"error\": \"not found\"}");
        } else if (path.equals("/lever/v0/postings/healthy")) {
            respond(ex, 200, "[{\"id\": \"1\", \"text\": \"Engineer\", \"categories\": {}}]");
        } else {
            respond(ex, 404, "{\"ok\": false}");
        }
    }

    private static void respond(HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
        ex.close();
    }
}
