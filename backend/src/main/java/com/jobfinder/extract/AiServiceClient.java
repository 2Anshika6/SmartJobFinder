package com.jobfinder.extract;

import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;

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

    private final RestClient client;

    public AiServiceClient(RestClient.Builder builder, AiServiceProperties properties) {
        this.client = builder.baseUrl(properties.baseUrl().toString())
                .requestFactory(timeoutFactory(properties.requestTimeout()))
                .build();
    }

    public ExtractionResponse extract(String jdText) {
        return client.post()
                .uri("/extract")
                .body(new ExtractRequest(jdText))
                .retrieve()
                .body(ExtractionResponse.class);
    }

    private static ClientHttpRequestFactory timeoutFactory(Duration timeout) {
        int millis = (int) Math.min(timeout.toMillis(), Integer.MAX_VALUE);
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(millis);
        factory.setReadTimeout(millis);
        return factory;
    }
}
