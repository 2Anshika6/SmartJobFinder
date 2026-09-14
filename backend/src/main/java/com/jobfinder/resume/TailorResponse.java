package com.jobfinder.resume;

import java.util.List;

/** Shape of the ai-service's {@code POST /resume/tailor} response. */
public record TailorResponse(
        List<Edit> edits,
        String claimGuardStatus,
        List<String> violations,
        String tailoredDocxBase64,
        String model,
        int promptVersion) {

    public record Edit(String section, String original, String revised, String rationale,
                       List<String> keywordsAdded) {
    }
}
