package com.jobfinder.s3;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.net.URI;
import java.time.Duration;

/**
 * @param bucket           versioning-enabled, SSE, public access blocked (provisioned outside the app; see infra/)
 * @param region           AWS region, or LocalStack's dummy region in dev
 * @param endpointOverride set only for LocalStack (dev/test); blank in production uses the real AWS endpoint.
 *                         A plain String, not a URI: {@code ${S3_ENDPOINT:}} resolves to "" when unset, and "" is
 *                         not a valid URI to bind against, so the blank check happens in code, not in the binder.
 * @param presignExpiry    how long a presigned GET handed to the ai-service stays valid
 */
@ConfigurationProperties(prefix = "jobfit.s3")
public record S3Properties(
        @DefaultValue("jobfit-resumes-dev") String bucket,
        @DefaultValue("ap-south-1") String region,
        @DefaultValue("") String endpointOverride,
        @DefaultValue("15m") Duration presignExpiry) {

    URI endpointOverrideUri() {
        return endpointOverride == null || endpointOverride.isBlank() ? null : URI.create(endpointOverride);
    }
}
