package com.jobfinder.ats;

import com.jobfinder.ats.AtsScanDtos.AtsDeltaView;
import com.jobfinder.ats.AtsScanDtos.ScanView;
import com.jobfinder.extract.AiServiceClient;
import com.jobfinder.job.Job;
import com.jobfinder.job.JobRepository;
import com.jobfinder.job.JobTech;
import com.jobfinder.job.JobTechRepository;
import com.jobfinder.resume.ClaimGuardStatus;
import com.jobfinder.resume.ResumeMaster;
import com.jobfinder.resume.ResumeMasterRepository;
import com.jobfinder.resume.ResumeParseResponse;
import com.jobfinder.resume.ResumeVariant;
import com.jobfinder.resume.ResumeVariantRepository;
import com.jobfinder.s3.S3Service;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

/**
 * Phase 8b (BEFORE, the master resume) and Phase 10 (AFTER, a tailored variant — same scorer, same job, a
 * different document). {@link #delta} is the number the whole tailoring feature exists to produce.
 */
@Service
@RequiredArgsConstructor
public class AtsScanService {

    private static final String DOCX_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    private final JobRepository jobs;
    private final JobTechRepository jobTech;
    private final ResumeMasterRepository resumeMasters;
    private final ResumeVariantRepository resumeVariants;
    private final AtsScorer scorer;
    private final AtsScanRepository scans;
    private final S3Service s3;
    private final AiServiceClient aiServiceClient;

    @Transactional
    public ScanView scanMasterBefore(Long jobId, Long userId) {
        Job job = jobs.findById(jobId).orElseThrow(() -> new EntityNotFoundException("Job " + jobId + " not found"));
        ResumeMaster master = resumeMasters.findFirstByUserIdOrderByUploadedAtDesc(userId)
                .orElseThrow(() -> new EntityNotFoundException("No resume uploaded for user " + userId));
        List<JobTech> skills = jobTech.findByJobIdOrderByRequirementAscSkillAsc(jobId);

        AtsScorer.Result result = scorer.score(buildInputFromMaster(master, job, skills));
        return ScanView.from(scans.save(newScan(job, userId, master.getId(), null, result)));
    }

    /** The variant must already be PASSED and uploaded (Phase 9) — there is nothing to scan otherwise. Re-parses
     *  the tailored .docx fresh (the same ai-service call Phase 7 uses) rather than trusting any cached text,
     *  since the whole point is to see the document as it will actually reach an ATS. */
    @Transactional
    public ScanView scanVariantAfter(Long variantId, Long userId) {
        ResumeVariant variant = resumeVariants.findByIdAndMasterUserId(variantId, userId)
                .orElseThrow(() -> new EntityNotFoundException("Resume variant " + variantId + " not found"));
        if (variant.getClaimGuardStatus() != ClaimGuardStatus.PASSED || variant.getS3Key() == null) {
            throw new IllegalArgumentException(
                    "Resume variant " + variantId + " has no downloadable tailored file to scan");
        }
        Job job = variant.getJob();
        List<JobTech> skills = jobTech.findByJobIdOrderByRequirementAscSkillAsc(job.getId());

        String presignedUrl = s3.presignedGetUrl(variant.getS3Key(), variant.getS3VersionId());
        ResumeParseResponse parsed = aiServiceClient.parseResume(presignedUrl, DOCX_CONTENT_TYPE, "variant.docx");
        AtsScorer.Result result = scorer.score(buildInputFromParsed(parsed, job, skills));

        return ScanView.from(scans.save(newScan(job, userId, variant.getMaster().getId(), variant, result)));
    }

    @Transactional(readOnly = true)
    public List<ScanView> history(Long jobId, Long userId) {
        return scans.findByJobIdAndUserIdOrderByScannedAtAsc(jobId, userId).stream().map(ScanView::from).toList();
    }

    /** Refuses to compare scans computed by different scorer versions — a re-tuned scorer makes the numbers
     *  incomparable, not just different (docs/PLAN.md, Phase 10). */
    @Transactional(readOnly = true)
    public AtsDeltaView delta(Long jobId, Long userId) {
        AtsScan after = scans.findFirstByJobIdAndUserIdAndPhaseOrderByScannedAtDesc(jobId, userId, ScanPhase.AFTER)
                .orElseThrow(() -> new EntityNotFoundException(
                        "No AFTER (tailored variant) ATS scan yet for job " + jobId));
        if (after.getMasterId() == null || after.getJdHash() == null) {
            throw new EntityNotFoundException("Repeat both scans to record their resume and posting versions");
        }
        AtsScan before = scans.findFirstByJobIdAndUserIdAndPhaseAndMasterIdAndJdHashOrderByScannedAtDescIdDesc(
                        jobId, userId, ScanPhase.BEFORE, after.getMasterId(), after.getJdHash())
                .orElseThrow(() -> new EntityNotFoundException(
                        "No BEFORE scan for the same master resume and posting version"));
        if (!before.getScorerVersion().equals(after.getScorerVersion())) {
            throw new IllegalArgumentException("Cannot compare scans from different scorer versions (before="
                    + before.getScorerVersion() + ", after=" + after.getScorerVersion() + ")");
        }
        return new AtsDeltaView(jobId, before.getTotalScore(), after.getTotalScore(),
                after.getTotalScore().subtract(before.getTotalScore()), before.getSubscoresJson(),
                after.getSubscoresJson(), before.getMissingKeywords(), after.getMissingKeywords(),
                before.getScorerVersion());
    }

    private static AtsScan newScan(Job job, Long userId, Long masterId, ResumeVariant variant,
                                   AtsScorer.Result result) {
        AtsScan scan = new AtsScan();
        scan.setJob(job);
        scan.setUserId(userId);
        scan.setMasterId(masterId);
        scan.setJdHash(job.getJdHash());
        scan.setResumeRef(variant == null ? ResumeRef.MASTER : ResumeRef.VARIANT);
        scan.setVariant(variant);
        scan.setPhase(variant == null ? ScanPhase.BEFORE : ScanPhase.AFTER);
        scan.setTotalScore(result.totalScore());
        scan.setSubscoresJson(result.subscores());
        scan.setMissingKeywords(result.missingKeywords());
        scan.setWarnings(result.warnings());
        scan.setScorerVersion(AtsScorer.VERSION);
        return scan;
    }

    private static AtsScorer.Input buildInputFromParsed(ResumeParseResponse parsed, Job job, List<JobTech> skills) {
        List<String> skillNames = parsed.skills().stream().map(ResumeParseResponse.SkillHit::skill).toList();
        return new AtsScorer.Input(parsed.rawText(), parsed.sections(), parsed.bullets(), skillNames,
                parsed.estimatedTotalYoe(), job, skills);
    }

    @SuppressWarnings("unchecked")
    private static AtsScorer.Input buildInputFromMaster(ResumeMaster master, Job job, List<JobTech> skills) {
        Map<String, Object> parsed = master.getParsedJson();
        Map<String, String> sections = (Map<String, String>) parsed.getOrDefault("sections", Map.of());
        List<String> bullets = (List<String>) parsed.getOrDefault("bullets", List.of());
        List<Map<String, Object>> skillMaps = (List<Map<String, Object>>) parsed.getOrDefault("skills", List.of());
        List<String> skillNames = skillMaps.stream().map(m -> String.valueOf(m.get("skill"))).toList();
        String rawText = String.valueOf(parsed.getOrDefault("rawText", ""));
        Object yoeRaw = parsed.get("estimatedTotalYoe");
        Integer estimatedYoe = yoeRaw == null ? null : ((Number) yoeRaw).intValue();
        return new AtsScorer.Input(rawText, sections, bullets, skillNames, estimatedYoe, job, skills);
    }
}
