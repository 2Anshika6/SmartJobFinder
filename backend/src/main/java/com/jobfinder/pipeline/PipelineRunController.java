package com.jobfinder.pipeline;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Status of background runs (tracker import, portal resolution, ...). */
@RestController
@RequestMapping("/api/pipeline-runs")
@RequiredArgsConstructor
public class PipelineRunController {

    private final PipelineRunRepository runs;

    public record RunView(Long id, String kind, PipelineRunStatus status, Instant startedAt, Instant finishedAt,
                          Map<String, Object> stats, String error) {

        static RunView from(PipelineRun r) {
            return new RunView(r.getId(), r.getKind(), r.getStatus(), r.getStartedAt(), r.getFinishedAt(),
                    r.getStatsJson(), r.getError());
        }
    }

    @GetMapping
    public List<RunView> recent() {
        return runs.findTop20ByOrderByStartedAtDesc().stream().map(RunView::from).toList();
    }

    @GetMapping("/{id}")
    public ResponseEntity<RunView> get(@PathVariable Long id) {
        return ResponseEntity.of(runs.findById(id).map(RunView::from));
    }
}
