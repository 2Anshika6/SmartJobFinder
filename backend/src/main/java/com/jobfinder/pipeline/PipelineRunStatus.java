package com.jobfinder.pipeline;

public enum PipelineRunStatus {
    RUNNING,
    SUCCEEDED,
    /** Finished, but some companies or jobs failed. */
    PARTIAL,
    FAILED
}
