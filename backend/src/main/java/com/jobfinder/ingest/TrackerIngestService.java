package com.jobfinder.ingest;

import com.jobfinder.pipeline.PipelineRun;
import com.jobfinder.pipeline.PipelineRunRepository;
import com.jobfinder.pipeline.PipelineRunStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Imports the company tracker. The workbook is always copied to a private temp file first: the original may be
 * open (and locked) in Excel, and nothing here ever writes to it. Each import is recorded as a pipeline_run.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TrackerIngestService {

    static final String RUN_KIND = "TRACKER_IMPORT";

    public record ImportResult(Long runId, int rowsRead, int created, int updated, int unchanged,
                               List<String> warnings) {
    }

    private final TrackerParser parser;
    private final TrackerImporter importer;
    private final PipelineRunRepository runs;
    private final TrackerProperties properties;

    /** Imports from the configured local path. */
    public ImportResult importConfigured() {
        Path source = properties.path();
        if (source == null || !Files.isRegularFile(source)) {
            throw new TrackerFormatException("No tracker file at the configured path; set JOBFIT_TRACKER_PATH or upload the file");
        }
        return importFrom(() -> Files.newInputStream(source));
    }

    /** Imports from an uploaded workbook. */
    public ImportResult importUpload(InputStreamSupplier upload) {
        return importFrom(upload);
    }

    @FunctionalInterface
    public interface InputStreamSupplier {
        InputStream open() throws IOException;
    }

    private ImportResult importFrom(InputStreamSupplier source) {
        PipelineRun run = new PipelineRun();
        run.setKind(RUN_KIND);
        run = runs.save(run);

        Path copy = null;
        try {
            copy = Files.createTempFile("jobfit-tracker-", ".xlsx");
            try (InputStream in = source.open()) {
                Files.copy(in, copy, StandardCopyOption.REPLACE_EXISTING);
            }
            TrackerParser.Result parsed = parser.parse(copy);
            TrackerImporter.Stats stats = importer.upsert(parsed.rows());

            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("rowsRead", parsed.rows().size());
            summary.put("created", stats.created());
            summary.put("updated", stats.updated());
            summary.put("unchanged", stats.unchanged());
            summary.put("warnings", parsed.warnings().size());
            finish(run, parsed.warnings().isEmpty() ? PipelineRunStatus.SUCCEEDED : PipelineRunStatus.PARTIAL,
                    summary, null);
            log.info("Tracker import run {}: {}", run.getId(), summary);

            return new ImportResult(run.getId(), parsed.rows().size(), stats.created(), stats.updated(),
                    stats.unchanged(), parsed.warnings());
        } catch (IOException e) {
            finish(run, PipelineRunStatus.FAILED, Map.of(), e.getClass().getSimpleName() + ": " + e.getMessage());
            throw new UncheckedIOException("Could not read the tracker file", e);
        } catch (RuntimeException e) {
            finish(run, PipelineRunStatus.FAILED, Map.of(), e.getClass().getSimpleName() + ": " + e.getMessage());
            throw e;
        } finally {
            deleteQuietly(copy);
        }
    }

    private void finish(PipelineRun run, PipelineRunStatus status, Map<String, Object> stats, String error) {
        run.setStatus(status);
        run.setFinishedAt(Instant.now());
        run.setStatsJson(stats);
        run.setError(error);
        runs.save(run);
    }

    private static void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            log.warn("Could not delete temp tracker copy {}", path, e);
        }
    }
}
