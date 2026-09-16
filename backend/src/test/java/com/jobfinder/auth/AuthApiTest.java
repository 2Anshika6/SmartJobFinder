package com.jobfinder.auth;

import com.jayway.jsonpath.JsonPath;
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

/** One account per person: register issues a working token, a second registration with the same email is
 *  rejected, a wrong password is rejected, and every route except /api/auth/** and /actuator/health demands
 *  a valid token — proven here via /api/profile/me, which also proves the token actually identifies you (it
 *  returns the name you registered with, not anyone else's). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AuthApiTest {

    @Autowired MockMvc mvc;

    @Test
    void registerThenUseTheTokenToFetchYourOwnProfile() throws Exception {
        String email = "auth" + UUID.randomUUID() + "@example.com";
        String response = mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
                        {"name": "Auth Test User", "email": "%s", "password": "correct-horse-battery"}
                        """.formatted(email)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.profile.email").value(email))
                .andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(response, "$.token");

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
    }

    @Test
    void loginWithTheRightPasswordWorksAndTheWrongOneDoesNot() throws Exception {
        String email = "login" + UUID.randomUUID() + "@example.com";
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
                        {"name": "Login Test", "email": "%s", "password": "correct-horse-battery"}
                        """.formatted(email)))
                .andExpect(status().isCreated());

        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
                        {"email": "%s", "password": "correct-horse-battery"}
                        """.formatted(email)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty());

        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
                        {"email": "%s", "password": "wrong-password-entirely"}
                        """.formatted(email)))
                .andExpect(status().isUnauthorized());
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
}
