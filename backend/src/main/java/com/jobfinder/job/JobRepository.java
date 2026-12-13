package com.jobfinder.job;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import jakarta.persistence.LockModeType;

import java.util.List;
import java.util.Optional;

public interface JobRepository extends JpaRepository<Job, Long> {

    @Query(value = "SELECT * FROM job WHERE company_id = :companyId AND jd_hash = :jdHash AND career_source_id IS NULL",
            nativeQuery = true)
    Optional<Job> findManualByCompanyIdAndJdHash(Long companyId, String jdHash);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Job> findLockedById(Long id);

    /** Company is fetched in the same query, so listing N jobs is one SELECT, not N+1. */
    @EntityGraph(attributePaths = "company")
    List<Job> findByOpenTrueOrderByLastSeenAtDesc();

    @EntityGraph(attributePaths = "company")
    Optional<Job> findWithCompanyById(Long id);
}
