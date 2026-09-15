package com.jobfinder.events;

import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.kafka.ConcurrentKafkaListenerContainerFactoryConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.listener.RecordInterceptor;

import java.nio.charset.StandardCharsets;

/**
 * Overrides Boot's default {@code kafkaListenerContainerFactory} bean (same name, same generic shape it would
 * otherwise auto-configure) purely to attach a {@link RecordInterceptor}: every listener — including the
 * {@code @RetryableTopic} retry/DLQ variants, which reuse this same factory — gets {@code runId} restored into
 * the MDC from the {@link Topics#HEADER_RUN_ID} header before it runs, and cleared after. Log lines and any
 * outbox events written during that invocation ({@link com.jobfinder.outbox.OutboxWriter}) then automatically
 * carry the same correlation id, with no call site having to pass it explicitly.
 */
@Configuration
public class RunIdPropagationConfig {

    @Bean
    public ConcurrentKafkaListenerContainerFactory<Object, Object> kafkaListenerContainerFactory(
            ConcurrentKafkaListenerContainerFactoryConfigurer configurer, ConsumerFactory<Object, Object> consumerFactory) {
        ConcurrentKafkaListenerContainerFactory<Object, Object> factory = new ConcurrentKafkaListenerContainerFactory<>();
        configurer.configure(factory, consumerFactory);
        factory.setRecordInterceptor(runIdInterceptor());
        return factory;
    }

    private RecordInterceptor<Object, Object> runIdInterceptor() {
        return new RecordInterceptor<>() {
            @Override
            public ConsumerRecord<Object, Object> intercept(ConsumerRecord<Object, Object> record,
                                                             Consumer<Object, Object> consumer) {
                Header header = record.headers().lastHeader(Topics.HEADER_RUN_ID);
                if (header != null) {
                    MDC.put(Topics.MDC_RUN_ID, new String(header.value(), StandardCharsets.UTF_8));
                } else {
                    MDC.remove(Topics.MDC_RUN_ID);
                }
                return record;
            }

            @Override
            public void afterRecord(ConsumerRecord<Object, Object> record, Consumer<Object, Object> consumer) {
                MDC.remove(Topics.MDC_RUN_ID);
            }
        };
    }
}
