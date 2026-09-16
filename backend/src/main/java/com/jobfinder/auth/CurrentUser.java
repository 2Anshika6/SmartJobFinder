package com.jobfinder.auth;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** The authenticated caller's own profile id, resolved from the JWT by {@link JwtAuthFilter}. Every controller
 *  that used to take an explicit {@code userId} parameter calls {@link #id()} instead — there is no "act as
 *  someone else" in this app, so that parameter only ever invited a mismatch bug, never served a real need. */
@Component
public class CurrentUser {

    /** SecurityConfig requires authentication on every route that reaches a controller using this, so a missing
     *  principal here means the security filter chain itself was misconfigured, not a normal request path. */
    public Long id() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof Long id)) {
            throw new AccessDeniedException("Not authenticated");
        }
        return id;
    }
}
