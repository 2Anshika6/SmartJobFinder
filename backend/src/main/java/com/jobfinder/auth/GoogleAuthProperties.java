package com.jobfinder.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param clientId OAuth client ID from Google Cloud Console (an "OAuth client ID" of type "Web application").
 *                 Empty disables Google sign-in rather than accepting a token meant for a different app.
 */
@ConfigurationProperties(prefix = "jobfit.auth")
public record GoogleAuthProperties(@DefaultValue("") String googleClientId) {
}
