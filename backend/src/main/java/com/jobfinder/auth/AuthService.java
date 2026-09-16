package com.jobfinder.auth;

import com.jobfinder.auth.AuthDtos.AuthResponse;
import com.jobfinder.auth.AuthDtos.LoginRequest;
import com.jobfinder.auth.AuthDtos.RegisterRequest;
import com.jobfinder.profile.ProfileDtos.ProfileView;
import com.jobfinder.profile.UserProfile;
import com.jobfinder.profile.UserProfileRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** One account per person: email is the login identity (already unique on user_profile) and registering
 *  creates the profile row directly — there is no separate "create a profile, then log in" step. */
@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserProfileRepository profiles;
    private final PasswordEncoder encoder;
    private final JwtService jwt;

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        if (profiles.findByEmailIgnoreCase(request.email()).isPresent()) {
            throw new EmailAlreadyRegisteredException(request.email());
        }
        UserProfile profile = new UserProfile();
        profile.setName(request.name());
        profile.setEmail(request.email());
        profile.setPasswordHash(encoder.encode(request.password()));
        profile = profiles.save(profile);
        return issue(profile);
    }

    @Transactional(readOnly = true)
    public AuthResponse login(LoginRequest request) {
        UserProfile profile = profiles.findByEmailIgnoreCase(request.email())
                // passwordHash is null for dev-era profiles that predate login (V9) — they can never match.
                .filter(p -> p.getPasswordHash() != null && encoder.matches(request.password(), p.getPasswordHash()))
                .orElseThrow(InvalidCredentialsException::new);
        return issue(profile);
    }

    private AuthResponse issue(UserProfile profile) {
        return new AuthResponse(jwt.generate(profile.getId(), profile.getEmail()), ProfileView.from(profile));
    }
}
