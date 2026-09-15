package com.jobfinder.events;

/** Kafka topic names. Broker auto-creation is off, so every topic used must be declared in {@link KafkaTopicsConfig}. */
public final class Topics {

    /** Raw postings from scrapers or manual import. Key: company_id, so one company's jobs stay ordered. */
    public static final String JOBS_DISCOVERED = "jobs.discovered";
    /** A new or changed job was stored. Key: job_id. */
    public static final String JOBS_NORMALIZED = "jobs.normalized";
    /** Skills were extracted from a JD. Key: job_id. */
    public static final String JD_EXTRACTED = "jd.extracted";
    /** The user's profile or skills changed; all matches need recomputing. Key: user_id. */
    public static final String PROFILE_UPDATED = "profile.updated";
    /** A fit score was computed. Key: job_id. */
    public static final String MATCH_COMPUTED = "match.computed";
    /** User asked for a tailored resume. Key: variant_id. */
    public static final String RESUME_TAILOR_REQUESTED = "resume.tailor.requested";
    /** Tailoring finished (passed or rejected by the claim guard). Key: variant_id. */
    public static final String RESUME_TAILOR_COMPLETED = "resume.tailor.completed";

    /** Retry topics are {@code <topic>.retry-0}, {@code <topic>.retry-1}; terminal failures go to {@code <topic>.dlq}. */
    public static final String RETRY_SUFFIX = ".retry";
    public static final String DLQ_SUFFIX = ".dlq";

    /** Record headers set by the outbox relay. */
    public static final String HEADER_EVENT_ID = "jobfit-event-id";
    public static final String HEADER_AGGREGATE_TYPE = "jobfit-aggregate-type";
    /** Correlates every event in one pipeline run (e.g. a scrape) end to end, including into the ai-service's
     *  logs via the {@code X-Run-Id} HTTP header. Carried in the MDC, not a method parameter, so it survives
     *  the whole outbox-write -> relay -> consume chain without every call site having to thread it through. */
    public static final String HEADER_RUN_ID = "jobfit-run-id";
    public static final String MDC_RUN_ID = "runId";

    private Topics() {
    }
}
