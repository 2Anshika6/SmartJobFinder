package com.jobfinder.job;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface JobTechRepository extends JpaRepository<JobTech, Long> {

    List<JobTech> findByJobIdOrderByRequirementAscSkillAsc(Long jobId);

    /**
     * Re-extraction replaces the skill set rather than merging into it, so a skill the JD no longer states (a
     * re-scrape with a trimmed JD) doesn't linger. A bulk statement, not a derived delete: Hibernate always
     * flushes pending inserts before pending deletes in the same transaction, so a caller that deletes then
     * re-inserts the same (job_id, skill) pair would otherwise hit uq_job_tech_skill.
     */
    @Modifying
    @Query("delete from JobTech t where t.job.id = :jobId")
    void deleteByJobId(@Param("jobId") Long jobId);
}
