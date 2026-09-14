package com.jobfinder.resume;

import java.time.Instant;
import java.util.Map;

public final class ResumeDtos {

    private ResumeDtos() {
    }

    public record ResumeMasterView(Long id, Long userId, String filename, String contentSha256, String parsedText,
                                   Map<String, Object> parsedJson, Instant uploadedAt) {

        static ResumeMasterView from(ResumeMaster m) {
            return new ResumeMasterView(m.getId(), m.getUser().getId(), m.getFilename(), m.getContentSha256(),
                    m.getParsedText(), m.getParsedJson(), m.getUploadedAt());
        }
    }
}
