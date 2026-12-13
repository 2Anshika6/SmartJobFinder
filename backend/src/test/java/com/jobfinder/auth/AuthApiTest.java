package com.jobfinder.auth;

import com.jobfinder.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** One account per person: register issues a working token immediately (no email step), a second registration
 *  with the same email is rejected, a wrong password is rejected, and every route except /api/auth/** and
 *  /actuator/health demands a valid token — proven here via /api/profile/me, which also proves the token
 *  actually identifies you (it returns the name you registered with, not anyone else's). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AuthApiTest {

    @Autowired MockMvc mvc;
    @Autowired com.jobfinder.profile.UserProfileRepository profiles;
    @Autowired org.springframework.security.crypto.password.PasswordEncoder encoder;

    @Test
    void registeringIssuesATokenImmediately() throws Exception {
        String email = "auth" + UUID.randomUUID() + "@example.com";
        String token = register(email);

        mvc.perform(get("/api/profile/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Auth Test User"))
                .andExpect(jsonPath("$.email").value(email));
    }

    @Test
    void registeringTheSameEmailTwiceIs409() throws Exception {
        String email = "dup" + UUID.randomUUID() + "@example.com";
        String body = """
                {"name": "First", "email": "%s", "password": "correct-horse-battery"}
                """.formatted(email);
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(body.replace(email, email.toUpperCase(java.util.Locale.ROOT))))
                .andExpect(status().isConflict());
    }

    @Test
    void loginWithTheRightPasswordWorksAndTheWrongOneDoesNot() throws Exception {
        String email = "login" + UUID.randomUUID() + "@example.com";
        register(email);
        login(email, "correct-horse-battery")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty());

        login(email, "wrong-password-entirely")
                .andExpect(status().isUnauthorized());
    }

    @Test
    void devEraProfilesWithNoPasswordCannotLogIn() throws Exception {
        var profile = com.jobfinder.profile.ProfileTestSupport.create(profiles, "Existing User");
        login(profile.getEmail(), "anything").andExpect(status().isUnauthorized());
    }

    @Test
    void protectedRouteWithoutATokenIs401() throws Exception {
        mvc.perform(get("/api/profile/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void protectedRouteWithAGarbageTokenIs401() throws Exception {
        mvc.perform(get("/api/profile/me").header("Authorization", "Bearer not-a-real-token"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void refusesPasswordsThatExceedBcryptByteLimit() throws Exception {
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
                        {"name":"Long Password","email":"%s@example.com","password":"%s"}
                        """.formatted(UUID.randomUUID(), "é".repeat(37))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void repeatedLoginAttemptsAreLimitedPerAccount() throws Exception {
        String body = """
                {"email":"%s@example.com","password":"wrong-password"}
                """.formatted(UUID.randomUUID());
        for (int attempt = 0; attempt < 8; attempt++) {
            mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isUnauthorized());
        }
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isTooManyRequests());
    }

    private String register(String email) throws Exception {
        String result = mvc.perform(registration(email)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.profile.email").value(email))
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        return com.jayway.jsonpath.JsonPath.read(result, "$.token");
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder registration(String email) {
        return post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
                {"name":"Auth Test User","email":"%s","password":"correct-horse-battery"}
                """.formatted(email));
    }

    private org.springframework.test.web.servlet.ResultActions login(String email, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
                {"email":"%s","password":"%s"}
                """.formatted(email, password)));
    }
}
