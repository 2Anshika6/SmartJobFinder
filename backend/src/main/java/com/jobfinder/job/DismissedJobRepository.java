package com.jobfinder.job;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface DismissedJobRepository extends JpaRepository<DismissedJob, Long> {

    Optional<DismissedJob> findByJobIdAndUserId(Long jobId, Long userId);

    List<DismissedJob> findByUserId(Long userId);

    void deleteByJobIdAndUserId(Long jobId, Long userId);
}
