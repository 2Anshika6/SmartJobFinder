package com.jobfinder.match;

import com.jobfinder.events.InvalidEventException;
import com.jobfinder.events.Topics;
import com.jobfinder.job.Job;
import com.jobfinder.job.JobRepository;
import com.jobfinder.job.JobTech;
import com.jobfinder.job.JobTechRepository;
import com.jobfinder.outbox.OutboxWriter;
import com.jobfinder.profile.UserProfile;
import com.jobfinder.profile.UserProfileRepository;
import com.jobfinder.profile.UserSkill;
import com.jobfinder.profile.UserSkillRepository;
import com.jobfinder.resume.ResumeMaster;
import com.jobfinder.resume.ResumeMasterRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;

/**
 * Recomputes job_match. Two triggers, same underlying work:
 * <ul>
 *   <li>{@code jd.extracted} — one job's skills changed, so recompute that job against every user.</li>
 *   <li>{@code profile.updated} — one user's profile/skills changed, so recompute every open job for them.</li>
 * </ul>
 * Both are cheap local computation (no network calls), so unlike portal resolution or scraping this runs
 * synchronously rather than behind a lock and a background executor — but like those two, each (job, user)
 * pair commits in its own transaction (via {@link TransactionTemplate}, not a method-level {@code @Transactional}
 * spanning the whole loop): recomputeForJob and recomputeForUser can race on the same pair (a jd.extracted
 * event and a profile-wide recompute landing at once), and Postgres aborts an entire transaction after any
 * statement error, so a lost race on one pair must never take the rest of the loop down with it.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MatchingService {

    private final JobRepository jobRepository;
    private final JobTechRepository jobTechRepository;
    private final UserProfileRepository userProfileRepository;
    private final UserSkillRepository userSkillRepository;
    private final ResumeMasterRepository resumeMasterRepository;
    private final JobMatchRepository jobMatchRepository;
    private final FitScorer fitScorer;
    private final TextOverlapScorer overlapScorer;
    private final OutboxWriter outbox;
    private final TransactionTemplate tx;

    public void recomputeForJob(Long jobId) {
        Job job = jobRepository.findById(jobId)
                .orElseThrow(() -> new InvalidEventException("Unknown job " + jobId));
        List<JobTech> skills = jobTechRepository.findByJobIdOrderByRequirementAscSkillAsc(jobId);
        TextOverlapScorer.Corpus corpus = buildCorpus();
        for (UserProfile user : userProfileRepository.findAll()) {
            computeAndSave(job, skills, user, corpus);
        }
    }

    /** @return how many open jobs were scored, for the manual-recompute endpoint's response. */
    public int recomputeForUser(Long userId) {
        UserProfile user = userProfileRepository.findById(userId)
                .orElseThrow(() -> new InvalidEventException("Unknown user " + userId));
        TextOverlapScorer.Corpus corpus = buildCorpus();
        List<Job> jobs = jobRepository.findByOpenTrueOrderByLastSeenAtDesc();
        int scored = 0;
        for (Job job : jobs) {
            List<JobTech> skills = jobTechRepository.findByJobIdOrderByRequirementAscSkillAsc(job.getId());
            if (computeAndSave(job, skills, user, corpus)) {
                scored++;
            }
        }
        return scored;
    }

    private TextOverlapScorer.Corpus buildCorpus() {
        List<String> documents = jobRepository.findByOpenTrueOrderByLastSeenAtDesc().stream()
                .map(j -> String.join(". ", j.getResponsibilities()))
                .toList();
        return overlapScorer.buildCorpus(documents);
    }

    private boolean computeAndSave(Job job, List<JobTech> skills, UserProfile user, TextOverlapScorer.Corpus corpus) {
        List<UserSkill> userSkills = userSkillRepository.findByUserId(user.getId());
        List<String> bullets = latestResumeBullets(user.getId());
        FitScorer.Result result = fitScorer.score(job, skills, user, userSkills, bullets, corpus);

        try {
            return Boolean.TRUE.equals(tx.execute(status -> {
                Job current = jobRepository.findLockedById(job.getId()).orElse(null);
                if (current == null || !current.isOpen() || !current.getJdHash().equals(job.getJdHash())
                        || "PENDING".equals(current.getJdExtractionMode())
                        || "FAILED".equals(current.getJdExtractionMode())) {
                    return false;
                }
                save(job, user, result);
                // Same transaction as the save (the outbox pattern requires that), so both roll back together
                // if the save below loses a unique-constraint race.
                outbox.enqueue(Topics.MATCH_COMPUTED, String.valueOf(job.getId()), "job_match",
                        job.getId() + ":" + user.getId(), MatchComputed.TYPE,
                        new MatchComputed(job.getId(), user.getId(), result.fitScore(), result.recommendation()));
                return true;
            }));
        } catch (DataIntegrityViolationException e) {
            // Lost a race with a concurrent recompute of the same (job, user, scorer_version) — the other write
            // already has a fresh score for the same deterministic inputs and its own outbox enqueue, so there
            // is nothing left to reconcile here.
            log.debug("Concurrent recompute already wrote job_match for job {} user {}", job.getId(), user.getId());
            return false;
        }
    }

    private void save(Job job, UserProfile user, FitScorer.Result result) {
        JobMatch match = jobMatchRepository
                .findByJobIdAndUserIdAndScorerVersion(job.getId(), user.getId(), FitScorer.VERSION)
                .orElseGet(JobMatch::new);
        match.setJob(job);
        match.setUser(user);
        match.setFitScore(result.fitScore());
        match.setSubscoresJson(result.subscores());
        match.setMatchedSkills(result.matchedSkills());
        match.setPartialSkills(result.partialSkills());
        match.setMissingSkills(result.missingSkills());
        match.setRecommendation(result.recommendation());
        match.setScorerVersion(FitScorer.VERSION);
        match.setComputedAt(Instant.now());
        jobMatchRepository.saveAndFlush(match);
    }

    @SuppressWarnings("unchecked")
    private List<String> latestResumeBullets(Long userId) {
        return resumeMasterRepository.findFirstByUserIdOrderByUploadedAtDesc(userId)
                .map(ResumeMaster::getParsedJson)
                .map(json -> (List<String>) json.getOrDefault("bullets", List.of()))
                .orElse(List.of());
    }
}
