package com.jobfinder.resume;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import java.util.List;
import java.util.Optional;

public interface ResumeVariantRepository extends JpaRepository<ResumeVariant, Long> {

    List<ResumeVariant> findByJobIdOrderByCreatedAtDesc(Long jobId);

    Optional<ResumeVariant> findByIdAndMasterUserId(Long id, Long userId);

    Optional<ResumeVariant> findByIdAndMasterUserIdAndJobId(Long id, Long userId, Long jobId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<ResumeVariant> findLockedByIdAndMasterUserIdAndJobId(Long id, Long userId, Long jobId);
}
