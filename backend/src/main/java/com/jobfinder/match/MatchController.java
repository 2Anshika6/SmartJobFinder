package com.jobfinder.match;

import com.jobfinder.auth.CurrentUser;
import com.jobfinder.match.MatchDtos.MatchView;
import com.jobfinder.match.MatchDtos.RecomputeResult;
import com.jobfinder.match.MatchDtos.SkillGapEntry;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequiredArgsConstructor
public class MatchController {

    private final JobMatchRepository jobMatches;
    private final MatchingService matchingService;
    private final JdbcClient jdbc;
    private final CurrentUser currentUser;

    @GetMapping("/api/matches")
    @Transactional(readOnly = true)
    public List<MatchView> list() {
        return jobMatches.findByUserIdAndScorerVersionAndJobOpenTrueOrderByFitScoreDesc(
                currentUser.id(), FitScorer.VERSION).stream().map(MatchView::from).toList();
    }

    @GetMapping("/api/matches/{jobId}")
    @Transactional(readOnly = true)
    public ResponseEntity<MatchView> get(@PathVariable Long jobId) {
        Long userId = currentUser.id();
        return jobMatches.findByJobIdAndUserIdAndScorerVersion(jobId, userId, FitScorer.VERSION)
                .map(MatchView::from)
                .map(ResponseEntity::ok)
                .orElseThrow(() -> new EntityNotFoundException(
                        "No match for job " + jobId + " and user " + userId + " at scorer " + FitScorer.VERSION));
    }

    /** Ranked by how many open jobs each missing skill would unlock — the highest-leverage thing to learn next. */
    @GetMapping("/api/skill-gap")
    public List<SkillGapEntry> skillGap(@RequestParam(defaultValue = "20") int limit) {
        return jdbc.sql("""
                        SELECT skill, count(*) AS job_count
                        FROM job_match jm JOIN job j ON j.id = jm.job_id
                        CROSS JOIN LATERAL unnest(jm.missing_skills) AS skill
                        WHERE jm.user_id = :userId AND jm.scorer_version = :scorerVersion AND j.is_open
                        GROUP BY skill
                        ORDER BY job_count DESC, skill ASC
                        LIMIT :limit
                        """)
                .param("userId", currentUser.id())
                .param("scorerVersion", FitScorer.VERSION)
                .param("limit", limit)
                .query((rs, n) -> new SkillGapEntry(rs.getString("skill"), rs.getLong("job_count")))
                .list();
    }

    /** Manual "recalculate" for the UI — the same work profile.updated triggers automatically, run synchronously
     *  since it's pure local computation with no external calls. */
    @PostMapping("/api/matches/recompute")
    public RecomputeResult recompute() {
        Long userId = currentUser.id();
        return new RecomputeResult(userId, matchingService.recomputeForUser(userId));
    }
}
