package com.jobfinder;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * If this context starts, every Flyway migration applied cleanly to Postgres 16 and every entity passed
 * Hibernate's schema validation.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class JobfinderApplicationTests {

    @Autowired
    Flyway flyway;

    @Test
    void migrationsApplyAndEntitiesMatchSchema() {
        assertThat(flyway.info().applied()).hasSameSizeAs(flyway.info().all());
        assertThat(flyway.info().pending()).isEmpty();
    }
}
