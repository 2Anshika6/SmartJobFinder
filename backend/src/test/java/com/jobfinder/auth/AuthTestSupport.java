package com.jobfinder.auth;

import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Every protected endpoint now needs a bearer token — this issues a real one (via the app's own JwtService,
 *  same secret it verifies with) for a given profile id, so a MockMvc test can act as that user without
 *  going through the actual register/login HTTP flow just to get a token:
 *  {@code mvc.perform(get("/api/matches").with(authAs(jwt, userId)))}. */
public final class AuthTestSupport {

    private AuthTestSupport() {
    }

    public static RequestPostProcessor authAs(JwtService jwt, Long userId) {
        String token = jwt.generate(userId, "test-user-" + userId + "@example.com");
        return request -> {
            request.addHeader("Authorization", "Bearer " + token);
            return request;
        };
    }
}
