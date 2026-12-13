package com.jobfinder.auth;

import com.jobfinder.auth.AuthDtos.AuthResponse;
import com.jobfinder.auth.AuthDtos.GoogleSignInRequest;
import com.jobfinder.auth.AuthDtos.LoginRequest;
import com.jobfinder.auth.AuthDtos.RegisterRequest;
import com.jobfinder.job.JdHasher;
import com.jobfinder.ratelimit.TokenBucketRateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;

/** The only endpoints reachable without a token (see SecurityConfig). */
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final TokenBucketRateLimiter limiter;

    private static final TokenBucketRateLimiter.Limit CLIENT_LIMIT = new TokenBucketRateLimiter.Limit(40, 0.5);
    private static final TokenBucketRateLimiter.Limit ACCOUNT_LIMIT = new TokenBucketRateLimiter.Limit(8, 1.0 / 30);

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthResponse register(@Valid @RequestBody RegisterRequest request, HttpServletRequest http) {
        limit("register", request.email(), http.getRemoteAddr());
        return authService.register(request);
    }

    @PostMapping("/login")
    public AuthResponse login(@Valid @RequestBody LoginRequest request, HttpServletRequest http) {
        limit("login", request.email(), http.getRemoteAddr());
        return authService.login(request);
    }

    @PostMapping("/google")
    public AuthResponse google(@Valid @RequestBody GoogleSignInRequest request, HttpServletRequest http) {
        limit("google", http.getRemoteAddr(), http.getRemoteAddr());
        return authService.googleSignIn(request.idToken());
    }

    private void limit(String action, String identity, String address) {
        String prefix = "rl:auth:" + action + ":";
        String account = JdHasher.hash(identity.strip().toLowerCase(Locale.ROOT));
        if (!limiter.tryAcquire(prefix + "client:" + address, CLIENT_LIMIT).acquired()
                || !limiter.tryAcquire(prefix + "account:" + account, ACCOUNT_LIMIT).acquired()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many attempts. Try again later.");
        }
    }
}
