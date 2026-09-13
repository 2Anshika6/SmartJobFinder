package com.jobfinder.ingest;

/** One company row from the tracker, already cleaned. Link fields are http(s) URLs or null. */
public record TrackerRow(
        int sourceRow,
        String name,
        String tier,
        String hqLocation,
        String whyTarget,
        String linkedinSearchUrl,
        String careersUrl,
        String priority,
        String status,
        String notes) {
}
