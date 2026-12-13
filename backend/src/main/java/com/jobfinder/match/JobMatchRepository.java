package com.jobfinder.match;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface JobMatchRepository extends JpaRepository<JobMatch, Long> {

    Optional<JobMatch> findByJobIdAndUserIdAndScorerVersion(Long jobId, Long userId, String scorerVersion);

    List<JobMatch> findByUserIdAndScorerVersionAndJobOpenTrueOrderByFitScoreDesc(Long userId, String scorerVersion);
}
