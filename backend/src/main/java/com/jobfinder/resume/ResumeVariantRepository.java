package com.jobfinder.resume;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ResumeVariantRepository extends JpaRepository<ResumeVariant, Long> {

    List<ResumeVariant> findByJobIdOrderByCreatedAtDesc(Long jobId);
}
