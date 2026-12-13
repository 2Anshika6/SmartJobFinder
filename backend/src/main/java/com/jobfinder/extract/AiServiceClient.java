package com.jobfinder.extract;

import com.jobfinder.events.Topics;
import com.jobfinder.resume.ResumeParseResponse;
import com.jobfinder.resume.TailorResponse;
import org.slf4j.MDC;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.List;

/**
 * The only place this backend talks HTTP to the ai-service. Deliberately synchronous, and deliberately lets any
 * failure (timeout, connection refused, non-2xx) propagate as an unchecked exception: the caller is a Kafka
 * listener, so a transient ai-service outage becomes a normal retryable failure ({@code @RetryableTopic}),
 * never something this class has to decide how to handle on its own.
 */
@Component
public class AiServiceClient {

    private record ExtractRequest(String jdText) {
    }

    private record ParseUrlRequest(String url, String contentType, String filename) {
    }

    private record TailorRequest(String jdText, String resumeUrl, List<String> requiredSkills,
                                 List<String> preferredSkills, List<String> approvedSkills) {
    }

    private final RestClient client;

    public AiServiceClient(RestClient.Builder builder, AiServiceProperties properties) {
        this.client = builder.baseUrl(properties.baseUrl().toString())
                .requestFactory(timeoutFactory(properties.requestTimeout()))
                // Carries the current pipeline run's correlation id (set into MDC by RunIdPropagationConfig's
                // listener interceptor) into the ai-service's own logs, so one runId traces the whole pipeline.
                .requestInterceptor((request, body, execution) -> {
                    if (properties.serviceToken() != null && !properties.serviceToken().isBlank()) {
                        request.getHeaders().set("X-JobFit-Service-Token", properties.serviceToken());
                    }
                    String runId = MDC.get(Topics.MDC_RUN_ID);
                    if (runId != null) {
                        request.getHeaders().add("X-Run-Id", runId);
                    }
                    return execution.execute(request, body);
                })
                .build();
    }

    public ExtractionResponse extract(String jdText) {
        return client.post()
                .uri("/extract")
                .body(new ExtractRequest(jdText))
                .retrieve()
                .body(ExtractionResponse.class);
    }

    /** {@code url} is a presigned S3 GET this class's caller generated; this method never sees an AWS credential
     *  and neither does the ai-service. */
    public ResumeParseResponse parseResume(String url, String contentType, String filename) {
        return client.post()
                .uri("/resume/parse")
                .body(new ParseUrlRequest(url, contentType, filename))
                .retrieve()
                .body(ResumeParseResponse.class);
    }

    /** {@code resumeUrl} is a presigned S3 GET for the master .docx; this method never sees an AWS credential. */
    public TailorResponse tailorResume(String jdText, String resumeUrl, List<String> requiredSkills,
                                       List<String> preferredSkills, List<String> approvedSkills) {
        return client.post()
                .uri("/resume/tailor")
                .body(new TailorRequest(jdText, resumeUrl, requiredSkills, preferredSkills, approvedSkills))
                .retrieve()
                .body(TailorResponse.class);
    }

    private static ClientHttpRequestFactory timeoutFactory(Duration timeout) {
        int millis = (int) Math.min(timeout.toMillis(), Integer.MAX_VALUE);
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(millis);
        factory.setReadTimeout(millis);
        return factory;
    }
}
