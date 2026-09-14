package com.jobfinder.s3;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * {@link S3Properties#endpointOverride()} is only ever set for LocalStack (dev's {@code s3} compose profile, or
 * tests) — in production the default credential chain and the real AWS endpoint are used, exactly like every
 * other AWS SDK app. This is the only place credentials are resolved; nothing downstream of {@link S3Service}
 * ever sees one (they see presigned URLs, if anything at all).
 */
@Configuration
public class S3Config {

    @Bean
    S3Client s3Client(S3Properties properties) {
        var builder = S3Client.builder().region(Region.of(properties.region()));
        if (properties.endpointOverrideUri() != null) {
            builder.endpointOverride(properties.endpointOverrideUri())
                    .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                    .credentialsProvider(testCredentials());
        }
        return builder.build();
    }

    @Bean
    S3Presigner s3Presigner(S3Properties properties) {
        var builder = S3Presigner.builder().region(Region.of(properties.region()));
        if (properties.endpointOverrideUri() != null) {
            builder.endpointOverride(properties.endpointOverrideUri())
                    .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                    .credentialsProvider(testCredentials());
        }
        return builder.build();
    }

    private static StaticCredentialsProvider testCredentials() {
        return StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test"));
    }
}
