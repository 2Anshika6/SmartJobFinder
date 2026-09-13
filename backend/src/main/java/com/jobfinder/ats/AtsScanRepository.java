package com.jobfinder.ats;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AtsScanRepository extends JpaRepository<AtsScan, Long> {

    List<AtsScan> findByJobIdOrderByScannedAtAsc(Long jobId);
}
