package com.jobfinder;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.GenericContainer;

/**
 * Full infrastructure for {@code @SpringBootTest}: Postgres, Kafka, Redis (see {@link SharedContainers}). Tests use
 * the main application.yml unchanged (there is deliberately no src/test/resources/application.yml, which would
 * replace it), so ddl-auto=validate and the Kafka client settings are exercised as in production.
 */
@TestConfiguration(proxyBeanMethods = false)
@Import(PostgresTestConfiguration.class)
public class TestcontainersConfiguration {

    /** A plain container has no {@code @ServiceConnection} support, so the bootstrap address is set as a property. */
    @Bean(destroyMethod = "")
    GenericContainer<?> kafkaContainer(DynamicPropertyRegistry properties) {
        properties.add("spring.kafka.bootstrap-servers", SharedContainers::kafkaBootstrapServers);
        // A dozen-plus @SpringBootTest classes each open their own Hikari pool against the one shared Postgres
        // container over a full suite run; the production default (10) adds up fast. Small is still plenty for
        // one test class's own traffic.
        properties.add("spring.datasource.hikari.maximum-pool-size", () -> "5");
        return SharedContainers.KAFKA;
    }

    @Bean(destroyMethod = "")
    @ServiceConnection(name = "redis")
    GenericContainer<?> redisContainer() {
        return SharedContainers.REDIS;
    }
}
