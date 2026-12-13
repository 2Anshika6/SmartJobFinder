package com.jobfinder.resume;

import com.jobfinder.events.InvalidEventException;
import com.jobfinder.events.Topics;
import com.jobfinder.extract.AiServiceClient;
import com.jobfinder.job.Job;
import com.jobfinder.job.JobRepository;
import com.jobfinder.job.JobTech;
import com.jobfinder.job.JobTechRepository;
import com.jobfinder.job.RequirementLevel;
import com.jobfinder.outbox.OutboxWriter;
import com.jobfinder.profile.UserSkill;
import com.jobfinder.profile.UserSkillRepository;
import com.jobfinder.resume.ResumeDtos.ResumeVariantView;
import com.jobfinder.s3.S3Service;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Phase 9. {@link #requestTailoring} creates the variant row and enqueues the work; the listener that consumes
 * {@code resume.tailor.requested} calls {@link #processTailoring}, which is where the claim guard's verdict
 * (already decided by the ai-service, deterministically, against the master resume and the user's approved
 * skills — see app/tailor.py) becomes durable: a REJECTED variant is saved with no S3 key, and
 * {@link ResumeDtos.ResumeVariantView#downloadable} is never true for it. Nothing in this class re-litigates
 * that verdict; it only persists it.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ResumeTailorService {

    private static final String TAILORED_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    private final JobRepository jobs;
    private final JobTechRepository jobTech;
    private final ResumeMasterRepository resumeMasters;
    private final ResumeVariantRepository variants;
    private final UserSkillRepository userSkills;
    private final S3Service s3;
    private final AiServiceClient aiServiceClient;
    private final OutboxWriter outbox;

    @Transactional
    public ResumeVariantView requestTailoring(Long jobId, Long userId) {
        Job job = jobs.findById(jobId).orElseThrow(() -> new EntityNotFoundException("Job " + jobId + " not found"));
        ResumeMaster master = resumeMasters.findFirstByUserIdOrderByUploadedAtDesc(userId)
                .orElseThrow(() -> new EntityNotFoundException("No resume uploaded for user " + userId));
        if (!master.getS3Key().toLowerCase(Locale.ROOT).endsWith(".docx")) {
            throw new IllegalArgumentException("Upload a DOCX master resume before requesting tailoring");
        }

        ResumeVariant variant = new ResumeVariant();
        variant.setMaster(master);
        variant.setJob(job);
        variant.setModel("pending");
        variant.setPromptVersion("pending");
        variant.setClaimGuardStatus(ClaimGuardStatus.PENDING);
        variant = variants.saveAndFlush(variant);

        outbox.enqueue(Topics.RESUME_TAILOR_REQUESTED, String.valueOf(variant.getId()), "resume_variant",
                String.valueOf(variant.getId()), ResumeTailorRequested.TYPE,
                new ResumeTailorRequested(variant.getId(), jobId, userId));

        return ResumeVariantView.from(variant);
    }

    @Transactional
    public void processTailoring(Long variantId, Long jobId, Long userId) {
        ResumeVariant variant = variants.findLockedByIdAndMasterUserIdAndJobId(variantId, userId, jobId)
                .orElseThrow(() -> new InvalidEventException("Unknown resume variant " + variantId));
        if (variant.getClaimGuardStatus() != ClaimGuardStatus.PENDING) {
            return;
        }
        Job job = variant.getJob();
        List<JobTech> skills = jobTech.findByJobIdOrderByRequirementAscSkillAsc(jobId);
        List<String> required = skills.stream().filter(s -> s.getRequirement() == RequirementLevel.REQUIRED)
                .map(JobTech::getSkill).toList();
        List<String> preferred = skills.stream().filter(s -> s.getRequirement() == RequirementLevel.PREFERRED)
                .map(JobTech::getSkill).toList();
        List<String> approved = userSkills.findByUserId(userId).stream()
                .filter(skill -> skill.getProficiency() != null).map(UserSkill::getSkill).toList();

        ResumeMaster master = variant.getMaster();
        String presignedUrl = s3.presignedGetUrl(master.getS3Key(), master.getS3VersionId());
        TailorResponse response = aiServiceClient.tailorResume(job.getJdRaw(), presignedUrl, required, preferred, approved);

        ClaimGuardStatus status = ClaimGuardStatus.valueOf(response.claimGuardStatus());
        if (status != ClaimGuardStatus.PASSED && status != ClaimGuardStatus.REJECTED
                || status == ClaimGuardStatus.PASSED
                && (response.tailoredDocxBase64() == null || response.tailoredDocxBase64().isBlank())) {
            throw new IllegalStateException("Invalid tailoring result");
        }
        variant.setModel(response.model());
        variant.setPromptVersion(String.valueOf(response.promptVersion()));
        variant.setClaimGuardStatus(status);
        variant.setDiffJson(diffOf(response));

        if (status == ClaimGuardStatus.PASSED) {
            byte[] docxBytes = Base64.getDecoder().decode(response.tailoredDocxBase64());
            String key = "variants/%d/%d/%d.docx".formatted(userId, jobId, variantId);
            S3Service.Uploaded uploaded = s3.upload(key, docxBytes, TAILORED_CONTENT_TYPE);
            variant.setS3Key(uploaded.key());
            variant.setS3VersionId(uploaded.versionId());
        } else {
            log.info("Resume variant {} rejected by the claim guard: {}", variantId, response.violations());
        }
        variants.save(variant);

        enqueueCompletion(variant);
    }

    @Transactional
    public void failTailoring(ResumeTailorRequested event) {
        variants.findLockedByIdAndMasterUserIdAndJobId(event.variantId(), event.userId(), event.jobId())
                .filter(variant -> variant.getClaimGuardStatus() == ClaimGuardStatus.PENDING)
                .ifPresent(variant -> {
                    variant.setClaimGuardStatus(ClaimGuardStatus.FAILED);
                    variant.setDiffJson(Map.of("failure", "Tailoring failed after processing. You can try again."));
                    enqueueCompletion(variant);
                });
    }

    private void enqueueCompletion(ResumeVariant variant) {
        Long id = variant.getId();
        outbox.enqueue(Topics.RESUME_TAILOR_COMPLETED, String.valueOf(id), "resume_variant",
                String.valueOf(id), ResumeTailorCompleted.TYPE,
                new ResumeTailorCompleted(id, variant.getJob().getId(), variant.getClaimGuardStatus()));
    }

    @Transactional(readOnly = true)
    public String download(Long variantId, Long userId) {
        ResumeVariant variant = variants.findByIdAndMasterUserId(variantId, userId)
                .filter(v -> v.getClaimGuardStatus() == ClaimGuardStatus.PASSED && v.getS3Key() != null)
                .orElseThrow(() -> new EntityNotFoundException("Tailored file unavailable for variant " + variantId));
        return s3.presignedDownloadUrl(variant.getS3Key(), variant.getS3VersionId(), "resume-" + variantId + ".docx");
    }

    @Transactional(readOnly = true)
    public Optional<ResumeVariantView> get(Long variantId, Long userId) {
        return variants.findByIdAndMasterUserId(variantId, userId).map(ResumeVariantView::from);
    }

    /** Everything but the file bytes — those live in S3, not duplicated into jsonb. */
    private static Map<String, Object> diffOf(TailorResponse response) {
        Map<String, Object> diff = new LinkedHashMap<>();
        diff.put("edits", response.edits());
        diff.put("violations", response.violations());
        return diff;
    }
}
