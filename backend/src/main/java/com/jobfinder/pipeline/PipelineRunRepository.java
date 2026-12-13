package com.jobfinder.pipeline;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;

public interface PipelineRunRepository extends JpaRepository<PipelineRun, Long> {

    List<PipelineRun> findTop20ByOrderByStartedAtDesc();

    @Modifying
    @Query("""
            UPDATE PipelineRun run SET run.status = :failed, run.finishedAt = :now,
                run.error = 'Worker heartbeat expired'
            WHERE run.status = :running AND run.heartbeatAt < :cutoff
            """)
    int failAbandoned(PipelineRunStatus running, PipelineRunStatus failed, Instant now, Instant cutoff);
}
