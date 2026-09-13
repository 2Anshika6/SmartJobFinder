package com.jobfinder.job;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface JobTechRepository extends JpaRepository<JobTech, Long> {

    List<JobTech> findByJobIdOrderByRequirementAscSkillAsc(Long jobId);
}
