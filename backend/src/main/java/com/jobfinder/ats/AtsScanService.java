package com.jobfinder.ats;

import com.jobfinder.ats.AtsScanDtos.ScanView;
import com.jobfinder.job.Job;
import com.jobfinder.job.JobRepository;
import com.jobfinder.job.JobTech;
import com.jobfinder.job.JobTechRepository;
import com.jobfinder.resume.ResumeMaster;
import com.jobfinder.resume.ResumeMasterRepository;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

/** Phase 8b. Scans the user's current master resume against a job — the BEFORE half of Phase 10's delta; the
 *  AFTER half (a tailored variant) is added once Phase 9 exists. */
@Service
@RequiredArgsConstructor
public class AtsScanService {

    private final JobRepository jobs;
    private final JobTechRepository jobTech;
    private final ResumeMasterRepository resumeMasters;
    private final AtsScorer scorer;
    private final AtsScanRepository scans;

    @Transactional
    public ScanView scanMasterBefore(Long jobId, Long userId) {
        Job job = jobs.findById(jobId).orElseThrow(() -> new EntityNotFoundException("Job " + jobId + " not found"));
        ResumeMaster master = resumeMasters.findFirstByUserIdOrderByUploadedAtDesc(userId)
                .orElseThrow(() -> new EntityNotFoundException("No resume uploaded for user " + userId));
        List<JobTech> skills = jobTech.findByJobIdOrderByRequirementAscSkillAsc(jobId);

        AtsScorer.Result result = scorer.score(buildInput(master, job, skills));

        AtsScan scan = new AtsScan();
        scan.setJob(job);
        scan.setResumeRef(ResumeRef.MASTER);
        scan.setPhase(ScanPhase.BEFORE);
        scan.setTotalScore(result.totalScore());
        scan.setSubscoresJson(result.subscores());
        scan.setMissingKeywords(result.missingKeywords());
        scan.setWarnings(result.warnings());
        scan.setScorerVersion(AtsScorer.VERSION);
        return ScanView.from(scans.save(scan));
    }

    @Transactional(readOnly = true)
    public List<ScanView> history(Long jobId) {
        return scans.findByJobIdOrderByScannedAtAsc(jobId).stream().map(ScanView::from).toList();
    }

    @SuppressWarnings("unchecked")
    private AtsScorer.Input buildInput(ResumeMaster master, Job job, List<JobTech> skills) {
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
