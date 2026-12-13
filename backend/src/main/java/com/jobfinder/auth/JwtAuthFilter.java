package com.jobfinder.auth;

import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/** Reads {@code Authorization: Bearer <token>} and, if valid, sets the security context's principal to the
 *  token's profile id (a plain {@code Long} — see {@link CurrentUser}). An invalid or absent token just leaves
 *  the context empty; {@link SecurityConfig} is what actually rejects the request for routes that require it. */
@Component
@RequiredArgsConstructor
public class JwtAuthFilter extends OncePerRequestFilter {

    private final JwtService jwt;

    /** Without this, an unhandled exception on an authenticated route (e.g. a downstream S3/AI-service failure)
     *  loses its 500 on Tomcat's internal forward to /error: this filter is skipped on that second pass by
     *  default, so the security context is empty and AuthorizationFilter rejects it as a misleading 401
     *  "Missing or invalid token" instead of the real error. */
    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response,
                                    @NonNull FilterChain chain) throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            try {
                Long userId = jwt.parseUserId(header.substring(7));
                SecurityContextHolder.getContext()
                        .setAuthentication(new UsernamePasswordAuthenticationToken(userId, null, List.of()));
            } catch (JwtException | IllegalArgumentException e) {
                // Expired, malformed, bad signature, non-numeric subject — all just "not authenticated."
            }
        }
        chain.doFilter(request, response);
    }
}
