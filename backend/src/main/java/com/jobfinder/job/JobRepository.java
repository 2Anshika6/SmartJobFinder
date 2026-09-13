package com.jobfinder.job;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface JobRepository extends JpaRepository<Job, Long> {

    Optional<Job> findByCompanyIdAndJdHash(Long companyId, String jdHash);

    /** Company is fetched in the same query, so listing N jobs is one SELECT, not N+1. */
    @EntityGraph(attributePaths = "company")
    List<Job> findByOpenTrueOrderByLastSeenAtDesc();

    @EntityGraph(attributePaths = "company")
    Optional<Job> findWithCompanyById(Long id);
}
