package com.jobfinder.profile;

import java.math.BigDecimal;
import java.util.UUID;

/** Creates a throwaway UserProfile row directly — tests need one to hang jobs/skills/resumes off of, but
 *  registering through the real auth flow (password hashing, a JWT nobody in these tests needs) would be
 *  pure overhead for what's just a foreign key target. */
public final class ProfileTestSupport {

    private ProfileTestSupport() {
    }

    public static Long operatorId(UserProfileRepository repo) {
        UserProfile operator = create(repo, "Catalog Operator");
        operator.setOperator(true);
        return repo.saveAndFlush(operator).getId();
    }

    public static UserProfile create(UserProfileRepository repo, String name) {
        return create(repo, name, name.toLowerCase(java.util.Locale.ROOT).replace(" ", ".")
                + "+" + UUID.randomUUID() + "@example.com");
    }

    public static UserProfile create(UserProfileRepository repo, String name, String email) {
        return create(repo, name, email, null);
    }

    public static UserProfile create(UserProfileRepository repo, String name, String email, BigDecimal totalYoe) {
        UserProfile profile = new UserProfile();
        profile.setName(name);
        profile.setEmail(email);
        profile.setTotalYoe(totalYoe);
        return repo.saveAndFlush(profile);
    }
}
