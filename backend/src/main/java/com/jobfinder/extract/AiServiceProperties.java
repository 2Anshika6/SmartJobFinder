package com.jobfinder.extract;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.net.URI;
import java.time.Duration;

/**
 * @param baseUrl        the Python ai-service (stateless HTTP compute; no DB connection, no AWS credentials)
 * @param requestTimeout LLM calls can be slow; generous but bounded so a stuck request still lands on retry
 */
@ConfigurationProperties(prefix = "jobfit.ai-service")
public record AiServiceProperties(
        @DefaultValue("http://localhost:8000") URI baseUrl,
        @DefaultValue("30s") Duration requestTimeout) {
}
