package com.jobfinder.resume;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobfinder.extract.AiServiceClient;
import com.jobfinder.profile.UserProfile;
import com.jobfinder.profile.UserProfileRepository;
import com.jobfinder.profile.UserProfileService;
import com.jobfinder.resume.ResumeDtos.ResumeMasterView;
import com.jobfinder.s3.S3Service;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.Set;

/**
 * Upload reuses an existing master for the same user and content hash. Reusing an older master makes it
 * current without writing another object or parsing the resume again.
 */
@Service
@RequiredArgsConstructor
public class ResumeService {

    private static final Set<String> ALLOWED_CONTENT_TYPES = Set.of("application/pdf",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document");

    private final ResumeMasterRepository resumes;
    private final UserProfileRepository profiles;
    private final UserProfileService profileService;
    private final S3Service s3;
    private final AiServiceClient aiServiceClient;
    private final ObjectMapper objectMapper;
    private final PendingResumeUploads pending;

    @Transactional
    public ResumeMasterView upload(Long userId, MultipartFile file) {
        UserProfile user = profiles.findLockedById(userId)
                .orElseThrow(() -> new EntityNotFoundException("User profile " + userId + " not found"));

        String contentType = file.getContentType();
        if (contentType == null || !ALLOWED_CONTENT_TYPES.contains(contentType)) {
            throw new IllegalArgumentException(
                    "Unsupported resume file type '" + contentType + "'; only PDF and DOCX are accepted");
        }
        byte[] bytes = readBytes(file);
        String sha256 = sha256Hex(bytes);

        Optional<ResumeMaster> existing = resumes.findByUserIdAndContentSha256(userId, sha256);
        if (existing.isPresent()) {
            ResumeMaster master = existing.get();
            ResumeMaster latest = resumes.findFirstByUserIdOrderByUploadedAtDesc(userId).orElseThrow();
            if (!master.getId().equals(latest.getId())) {
                master.setUploadedAt(Instant.now());
            }
            return ResumeMasterView.from(master);
        }

        String extension = contentType.contains("pdf") ? "pdf" : "docx";
        String key = "master/%d/%s.%s".formatted(userId, UUID.randomUUID(), extension);
        pending.reserve(key);
        pending.lock(key);
        S3Service.Uploaded uploaded = s3.upload(key, bytes, contentType);
        String presignedUrl = s3.presignedGetUrl(uploaded.key(), uploaded.versionId());

        ResumeParseResponse parsed = aiServiceClient.parseResume(presignedUrl, contentType, file.getOriginalFilename());

        ResumeMaster master = new ResumeMaster();
        master.setUser(user);
        master.setS3Bucket(uploaded.bucket());
        master.setS3Key(uploaded.key());
        master.setS3VersionId(uploaded.versionId());
        master.setFilename(file.getOriginalFilename() != null ? file.getOriginalFilename() : "resume." + extension);
        master.setContentSha256(sha256);
        master.setParsedText(parsed.rawText());
        master.setParsedJson(toMap(parsed));
        master = resumes.saveAndFlush(master);

        List<String> names = parsed.skills().stream().map(ResumeParseResponse.SkillHit::skill).toList();
        List<String> categories = parsed.skills().stream().map(ResumeParseResponse.SkillHit::category).toList();
        profileService.seedFromParse(userId, names, categories);
        pending.complete(key);

        return ResumeMasterView.from(master);
    }

    @Transactional(readOnly = true)
    public Optional<ResumeMasterView> latest(Long userId) {
        return resumes.findFirstByUserIdOrderByUploadedAtDesc(userId).map(ResumeMasterView::from);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> toMap(ResumeParseResponse parsed) {
        return objectMapper.convertValue(parsed, Map.class);
    }

    private static byte[] readBytes(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read uploaded resume", e);
        }
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
