package com.jobfinder.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobfinder.profile.UserProfileRepository;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import java.io.IOException;
import java.util.Map;

/**
 * Stateless JWT auth for the whole API. Everything requires a valid token except registering, logging in, and
 * the health check — there is no public read-only browsing mode; "log in" is the front door to the app, not a
 * gate in front of personal data only (docs/PLAN.md originally punted auth to Cloudflare Access in front of a
 * single-user deployment; this replaces that with real per-account login now that more than one person uses it).
 */
@Configuration
@EnableWebSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthFilter jwtAuthFilter;
    private final UserProfileRepository profiles;

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http, ObjectMapper mapper) throws Exception {
        http
                // Stateless bearer-token API: no session cookie exists for a forged request to ride on.
                .csrf(csrf -> csrf.disable())
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/auth/**", "/actuator/health").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/companies", "/api/jobs", "/api/jobs/fetch-preview",
                                "/api/ingest/**", "/api/career-sources", "/api/career-sources/**", "/api/scrape")
                        .access((authentication, request) -> new AuthorizationDecision(
                                authentication.get().getPrincipal() instanceof Long id
                                        && profiles.existsByIdAndOperatorTrue(id)))
                        .anyRequest().authenticated())
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, failure) ->
                                writeProblem(response, mapper, HttpStatus.UNAUTHORIZED, "Missing or invalid token"))
                        .accessDeniedHandler((request, response, failure) ->
                                writeProblem(response, mapper, HttpStatus.FORBIDDEN, "You cannot perform this action")))
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    private static void writeProblem(HttpServletResponse response, ObjectMapper mapper, HttpStatus status,
                                     String detail) throws IOException {
        // Sending the response directly keeps the servlet error dispatch from authorizing it a second time.
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        mapper.writeValue(response.getOutputStream(), Map.of(
                "title", status.getReasonPhrase(), "status", status.value(), "detail", detail));
    }
}
