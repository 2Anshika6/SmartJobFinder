package com.jobfinder.auth;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;

/** Issues and validates the app's own JWTs — HS256, one secret shared between issuing and verifying (there's
 *  no separate auth server here, so asymmetric keys would be pure overhead). */
@Component
public class JwtService {

    private final SecretKey key;
    private final Duration expiry;

    public JwtService(JwtProperties properties) {
        this.key = Keys.hmacShaKeyFor(properties.secret().getBytes(StandardCharsets.UTF_8));
        this.expiry = properties.expiry();
    }

    public String generate(Long userId, String email) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("email", email)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(expiry)))
                .signWith(key)
                .compact();
    }

    /** Throws {@link io.jsonwebtoken.JwtException} (expired, malformed, bad signature) or
     *  {@link NumberFormatException} on anything invalid — {@link JwtAuthFilter} treats all of it the same way:
     *  the request just stays unauthenticated, never a 500. */
    public Long parseUserId(String token) {
        String subject = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload().getSubject();
        return Long.valueOf(subject);
    }
}
