package com.jobfinder.job;

import com.jayway.jsonpath.JsonPath;
import com.jobfinder.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class JobApiTest {

    @Autowired
    MockMvc mvc;

    @Test
    void addingTheSameJobTwiceReturnsTheExistingJob() throws Exception {
        long companyId = createCompany("Initech");
        String body = """
                {"companyId": %d, "title": "Java Developer", "remoteType": "HYBRID",
                 "jdRaw": "We need Spring Boot and PostgreSQL.", "minYoe": 2, "maxYoe": 5}
                """.formatted(companyId);

        String first = mvc.perform(post("/api/jobs").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.summary.companyName").value("Initech"))
                .andReturn().getResponse().getContentAsString();
        Integer jobId = JsonPath.read(first, "$.summary.id");

        mvc.perform(post("/api/jobs").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.id").value(jobId));

        mvc.perform(get("/api/jobs/{id}", jobId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.remoteType").value("HYBRID"));
    }

    @Test
    void unknownCompanyIs404AndInvalidBodyIs400() throws Exception {
        mvc.perform(post("/api/jobs").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"companyId\": 999999, \"title\": \"X\", \"jdRaw\": \"Y\"}"))
                .andExpect(status().isNotFound());

        mvc.perform(post("/api/jobs").contentType(MediaType.APPLICATION_JSON).content("{\"title\": \"\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void duplicateCompanyNameIs409() throws Exception {
        createCompany("Umbrella");
        mvc.perform(post("/api/companies").contentType(MediaType.APPLICATION_JSON).content("{\"name\": \"Umbrella\"}"))
                .andExpect(status().isConflict());
    }

    private long createCompany(String name) throws Exception {
        String response = mvc.perform(post("/api/companies").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\": \"" + name + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(response, "$.id")).longValue();
    }
}
