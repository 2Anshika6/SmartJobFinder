package com.jobfinder.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * @param secret HS256 signing key, at least 32 bytes. Required (see {@code jobfit.auth.jwt-secret} in
 *               application.yml, no default) — the app refuses to start rather than sign tokens with a
 *               guessable key.
 * @param expiry how long a token stays valid after login. There is no refresh token, so this is also the
 *               longest anyone stays signed in without entering their password again.
 */
@ConfigurationProperties(prefix = "jobfit.auth")
public record JwtProperties(String secret, @DefaultValue("7d") Duration expiry) {
}
