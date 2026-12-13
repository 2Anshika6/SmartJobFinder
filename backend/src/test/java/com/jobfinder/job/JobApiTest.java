package com.jobfinder.job;

import com.jayway.jsonpath.JsonPath;
import com.jobfinder.TestcontainersConfiguration;
import com.jobfinder.auth.JwtService;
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

import static com.jobfinder.auth.AuthTestSupport.authAs;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class JobApiTest {

    static final HttpServer AI_SERVICE;

    static {
        try {
            AI_SERVICE = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        // A manual job add now triggers synchronous extraction (JobController.addJob); no skills are asserted
        // here, so an empty-but-valid response is enough.
        AI_SERVICE.createContext("/extract", JobApiTest::handleExtract);
        AI_SERVICE.start();
    }

    @DynamicPropertySource
    static void aiServiceUrl(DynamicPropertyRegistry registry) {
        registry.add("jobfit.ai-service.base-url", () -> "http://127.0.0.1:" + AI_SERVICE.getAddress().getPort());
    }

    @AfterAll
    static void stopServer() {
        AI_SERVICE.stop(0);
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    JwtService jwt;

    @Autowired UserProfileRepository operatorProfiles;
    private Long operatorId;

    @org.junit.jupiter.api.BeforeEach
    void createCatalogOperator() {
        operatorId = ProfileTestSupport.operatorId(operatorProfiles);
    }

    @Test
    void normalUsersCanReadCatalogButCannotOperateIt() throws Exception {
        Long userId = ProfileTestSupport.create(operatorProfiles, "Catalog Reader").getId();
        mvc.perform(get("/api/companies").with(authAs(jwt, userId))).andExpect(status().isOk());
        for (String path : java.util.List.of("/api/companies", "/api/jobs", "/api/jobs/fetch-preview",
                "/api/ingest/tracker", "/api/career-sources/resolve", "/api/scrape")) {
            mvc.perform(post(path).with(authAs(jwt, userId)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.detail").value("You cannot perform this action"));
        }
        mvc.perform(post("/api/scrape"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Missing or invalid token"));
    }

    @Test
    void addingTheSameJobTwiceReturnsTheExistingJob() throws Exception {
        long companyId = createCompany("Initech");
        String body = """
                {"companyId": %d, "title": "Java Developer", "remoteType": "HYBRID",
                 "jdRaw": "We need Spring Boot and PostgreSQL.", "minYoe": 2, "maxYoe": 5}
                """.formatted(companyId);

        String first = mvc.perform(post("/api/jobs").with(authAs(jwt, operatorId))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.summary.companyName").value("Initech"))
                .andReturn().getResponse().getContentAsString();
        Integer jobId = JsonPath.read(first, "$.summary.id");

        mvc.perform(post("/api/jobs").with(authAs(jwt, operatorId)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.id").value(jobId));

        mvc.perform(get("/api/jobs/{id}", jobId).with(authAs(jwt, operatorId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.remoteType").value("HYBRID"));
    }

    @Test
    void unknownCompanyIs404AndInvalidBodyIs400() throws Exception {
        mvc.perform(post("/api/jobs").with(authAs(jwt, operatorId)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"companyId\": 999999, \"title\": \"X\", \"jdRaw\": \"Y\"}"))
                .andExpect(status().isNotFound());

        mvc.perform(post("/api/jobs").with(authAs(jwt, operatorId)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\": \"\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void duplicateCompanyNameIs409() throws Exception {
        createCompany("Umbrella");
        mvc.perform(post("/api/companies").with(authAs(jwt, operatorId)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\": \"Umbrella\"}"))
                .andExpect(status().isConflict());
    }

    private long createCompany(String name) throws Exception {
        String response = mvc.perform(post("/api/companies").with(authAs(jwt, operatorId)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\": \"" + name + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(response, "$.id")).longValue();
    }

    private static void handleExtract(HttpExchange ex) throws IOException {
        try (var in = ex.getRequestBody()) {
            in.readAllBytes();
        }
        String body = """
                {"minYoe": null, "maxYoe": null, "llmUsed": false, "promptVersion": 1, "responsibilities": [],
                 "skills": []}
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
