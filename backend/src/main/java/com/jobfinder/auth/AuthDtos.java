package com.jobfinder.auth;

import com.jobfinder.profile.ProfileDtos.ProfileView;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public final class AuthDtos {

    private AuthDtos() {
    }

    public record RegisterRequest(
            @NotBlank @Size(max = 200) String name,
            @NotBlank @Email @Size(max = 320) String email,
            // BCrypt silently ignores bytes past 72 — reject rather than let a long password be truncated
            // without the user knowing.
            @NotBlank @Size(min = 8, max = 72) String password) {
    }

    public record LoginRequest(@NotBlank @Email String email, @NotBlank String password) {
    }

    public record AuthResponse(String token, ProfileView profile) {
    }

    public record GoogleSignInRequest(@NotBlank String idToken) {
    }
}
