package com.jobfinder.match;

import java.math.BigDecimal;

/** Payload of {@code match.computed}: a job_match row was (re)written. Consumed by the Notifier (future phase). */
public record MatchComputed(Long jobId, Long userId, BigDecimal fitScore, Recommendation recommendation) {

    public static final String TYPE = "MatchComputed";
}
