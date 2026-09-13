package com.jobfinder.application;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface JobApplicationRepository extends JpaRepository<JobApplication, Long> {

    Optional<JobApplication> findByJobId(Long jobId);

    List<JobApplication> findByStatus(ApplicationStatus status);
}
