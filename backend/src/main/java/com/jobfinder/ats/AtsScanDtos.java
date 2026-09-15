package com.jobfinder.ats;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public final class AtsScanDtos {

    private AtsScanDtos() {
    }

    public record ScanView(Long id, Long jobId, ResumeRef resumeRef, Long variantId, ScanPhase phase,
                           BigDecimal totalScore, Map<String, Object> subscores, List<String> missingKeywords,
                           List<String> warnings, String scorerVersion, Instant scannedAt) {

        static ScanView from(AtsScan s) {
            return new ScanView(s.getId(), s.getJob().getId(), s.getResumeRef(),
                    s.getVariant() == null ? null : s.getVariant().getId(), s.getPhase(), s.getTotalScore(),
                    s.getSubscoresJson(), s.getMissingKeywords(), s.getWarnings(), s.getScorerVersion(),
                    s.getScannedAt());
        }
    }

    /** Phase 10. {@code delta} is positive when tailoring helped. */
    public record AtsDeltaView(Long jobId, BigDecimal beforeScore, BigDecimal afterScore, BigDecimal delta,
                               Map<String, Object> beforeSubscores, Map<String, Object> afterSubscores,
                               List<String> beforeMissingKeywords, List<String> afterMissingKeywords,
                               String scorerVersion) {
    }
}
