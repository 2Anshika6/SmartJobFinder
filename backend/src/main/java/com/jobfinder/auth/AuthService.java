package com.jobfinder.auth;

import com.jobfinder.auth.AuthDtos.AuthResponse;
import com.jobfinder.auth.AuthDtos.LoginRequest;
import com.jobfinder.auth.AuthDtos.RegisterRequest;
import com.jobfinder.auth.GoogleTokenVerifier.Identity;
import com.jobfinder.profile.ProfileDtos.ProfileView;
import com.jobfinder.profile.UserProfile;
import com.jobfinder.profile.UserProfileRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;

/** One account per person: email is the login identity (already unique on user_profile) and registering
 *  creates the profile row directly — there is no separate "create a profile, then log in" step. Neither
 *  path has an unverified state to resolve: a password account is trusted at creation (it's the email the
 *  person typed, same as any other site's signup), and a Google account was already verified by Google. */
@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserProfileRepository profiles;
    private final PasswordEncoder encoder;
    private final JwtService jwt;
    private final GoogleTokenVerifier googleVerifier;

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        String email = request.email().strip().toLowerCase(Locale.ROOT);
        if (request.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException("Password must be at most 72 UTF-8 bytes");
        }
        if (email.endsWith("@recovery.invalid") || profiles.findByEmailIgnoreCase(email).isPresent()
                || profiles.isReservedCollisionEmail(email)) {
            throw new EmailAlreadyRegisteredException(email);
        }
        UserProfile profile = new UserProfile();
        profile.setName(request.name());
        profile.setEmail(email);
        profile.setPasswordHash(encoder.encode(request.password()));
        profile.setEmailVerifiedAt(Instant.now());
        profiles.saveAndFlush(profile);
        return issue(profile);
    }

    @Transactional
    public AuthResponse login(LoginRequest request) {
        if (request.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new InvalidCredentialsException();
        }
        UserProfile profile = profiles.findLockedByEmailIgnoreCase(request.email())
                // passwordHash is null for dev-era profiles that predate login (V9) or Google-only accounts.
                .filter(p -> p.getPasswordHash() != null && encoder.matches(request.password(), p.getPasswordHash()))
                .orElseThrow(InvalidCredentialsException::new);
        return issue(profile);
    }

    /** Google has already verified the email and the signature on the token, so there's no password to check —
     *  a matching or newly created profile goes straight to {@link #issue}. */
    @Transactional
    public AuthResponse googleSignIn(String idToken) {
        Identity identity = googleVerifier.verify(idToken);
        String email = identity.email().strip().toLowerCase(Locale.ROOT);
        UserProfile profile = profiles.findLockedByEmailIgnoreCase(email).orElseGet(() -> {
            UserProfile created = new UserProfile();
            created.setName(identity.name());
            created.setEmail(email);
            return created;
        });
        if (profile.getEmailVerifiedAt() == null) {
            profile.setEmailVerifiedAt(Instant.now());
        }
        profiles.saveAndFlush(profile);
        return issue(profile);
    }

    private AuthResponse issue(UserProfile profile) {
        return new AuthResponse(jwt.generate(profile.getId(), profile.getEmail()), ProfileView.from(profile));
    }
}
