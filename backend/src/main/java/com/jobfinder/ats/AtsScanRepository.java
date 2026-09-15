package com.jobfinder.ats;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AtsScanRepository extends JpaRepository<AtsScan, Long> {

    List<AtsScan> findByJobIdOrderByScannedAtAsc(Long jobId);

    Optional<AtsScan> findFirstByJobIdAndPhaseOrderByScannedAtDesc(Long jobId, ScanPhase phase);
}
