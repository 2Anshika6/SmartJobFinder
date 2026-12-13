package com.jobfinder.profile;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;

public interface UserProfileRepository extends JpaRepository<UserProfile, Long> {

    Optional<UserProfile> findByEmailIgnoreCase(String email);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<UserProfile> findLockedByEmailIgnoreCase(String email);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<UserProfile> findLockedById(Long id);

    boolean existsByIdAndOperatorTrue(Long id);

    @Query(value = "SELECT EXISTS (SELECT 1 FROM account_email_collision WHERE lower(previous_email) = lower(:email))",
            nativeQuery = true)
    boolean isReservedCollisionEmail(String email);
}
