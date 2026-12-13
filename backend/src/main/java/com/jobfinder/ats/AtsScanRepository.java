package com.jobfinder.ats;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AtsScanRepository extends JpaRepository<AtsScan, Long> {

    List<AtsScan> findByJobIdAndUserIdOrderByScannedAtAsc(Long jobId, Long userId);

    Optional<AtsScan> findFirstByJobIdAndUserIdAndPhaseOrderByScannedAtDesc(Long jobId, Long userId, ScanPhase phase);

    Optional<AtsScan> findFirstByJobIdAndUserIdAndPhaseAndMasterIdAndJdHashOrderByScannedAtDescIdDesc(
            Long jobId, Long userId, ScanPhase phase, Long masterId, String jdHash);
}
