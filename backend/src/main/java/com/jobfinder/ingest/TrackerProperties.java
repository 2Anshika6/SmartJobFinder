package com.jobfinder.ingest;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;

/**
 * @param path the tracker workbook used when no file is uploaded. Local development only; a deployed instance
 *             receives the file as an upload instead.
 */
@ConfigurationProperties(prefix = "jobfit.tracker")
public record TrackerProperties(Path path) {
}
