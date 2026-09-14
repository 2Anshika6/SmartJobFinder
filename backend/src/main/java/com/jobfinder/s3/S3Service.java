package com.jobfinder.s3;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;

/** The only class in this backend that touches S3. Resumes only — this is not a general-purpose file store. */
@Service
@RequiredArgsConstructor
public class S3Service {

    public record Uploaded(String bucket, String key, String versionId) {
    }

    private final S3Client s3;
    private final S3Presigner presigner;
    private final S3Properties properties;

    public Uploaded upload(String key, byte[] content, String contentType) {
        var response = s3.putObject(PutObjectRequest.builder()
                        .bucket(properties.bucket())
                        .key(key)
                        .contentType(contentType)
                        .build(),
                RequestBody.fromBytes(content));
        return new Uploaded(properties.bucket(), key, response.versionId());
    }

    /** A short-lived GET the ai-service can fetch the object with, without ever holding an AWS credential. */
    public String presignedGetUrl(String key, String versionId) {
        var getRequest = GetObjectRequest.builder()
                .bucket(properties.bucket())
                .key(key)
                .versionId(versionId)
                .build();
        var presignRequest = GetObjectPresignRequest.builder()
                .signatureDuration(properties.presignExpiry())
                .getObjectRequest(getRequest)
                .build();
        return presigner.presignGetObject(presignRequest).url().toString();
    }
}
