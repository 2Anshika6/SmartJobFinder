package com.jobfinder;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.containers.PostgreSQLContainer;

/** Postgres only, for slices like {@code @DataJpaTest} that don't need Kafka or Redis. */
@TestConfiguration(proxyBeanMethods = false)
public class PostgresTestConfiguration {

    /** destroyMethod "" keeps a closing context from stopping the container other contexts still use. */
    @Bean(destroyMethod = "")
    @ServiceConnection
    PostgreSQLContainer<?> postgresContainer() {
        return SharedContainers.POSTGRES;
    }
}
