package com.jobfinder.resume;

import java.time.Instant;
import java.util.Map;

public final class ResumeDtos {

    private ResumeDtos() {
    }

    public record ResumeMasterView(Long id, Long userId, String filename, String contentSha256, String parsedText,
                                   Map<String, Object> parsedJson, Instant uploadedAt, boolean supportsTailoring) {

        static ResumeMasterView from(ResumeMaster m) {
            return new ResumeMasterView(m.getId(), m.getUser().getId(), m.getFilename(), m.getContentSha256(),
                    m.getParsedText(), m.getParsedJson(), m.getUploadedAt(), m.supportsTailoring());
        }
    }

    public record ResumeVariantView(Long id, Long masterId, Long jobId, String model, String promptVersion,
                                    Map<String, Object> diffJson, ClaimGuardStatus claimGuardStatus,
                                    boolean downloadable, Instant createdAt) {

        static ResumeVariantView from(ResumeVariant v) {
            return new ResumeVariantView(v.getId(), v.getMaster().getId(), v.getJob().getId(), v.getModel(),
                    v.getPromptVersion(), v.getDiffJson(), v.getClaimGuardStatus(),
                    v.getClaimGuardStatus() == ClaimGuardStatus.PASSED && v.getS3Key() != null, v.getCreatedAt());
        }
    }
}
