package com.jobfinder;

import com.jobfinder.config.LegacyHistoryArchive;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class LegacyHistoryMigrationTest {
    @Test
    void preservesVersionNineHistoryAndRestoresOnlyLinkedRows() {
        var postgres = SharedContainers.POSTGRES;
        postgres.start();
        String schema = "archive_" + UUID.randomUUID().toString().replace("-", "");
        String url = postgres.getJdbcUrl();
        var source = new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema,
                postgres.getUsername(), postgres.getPassword());
        var flyway = Flyway.configure().dataSource(source).schemas(schema).callbacks(new LegacyHistoryArchive());
        flyway.target("9").load().migrate();
        var jdbc = JdbcClient.create(source);
        jdbc.sql("INSERT INTO company (id, name) VALUES (42, 'Legacy Co')").update();
        jdbc.sql("""
                INSERT INTO job (id, company_id, title, jd_raw, jd_hash)
                VALUES (42, 42, 'Engineer', 'Job description', repeat('a', 64)),
                       (43, 42, 'Developer', 'Another job', repeat('b', 64))
                """).update();
        jdbc.sql("INSERT INTO user_profile (id, name, email) VALUES (42, 'Legacy User', 'legacy@example.com')").update();
        jdbc.sql("""
                INSERT INTO user_profile (id, name, email, password_hash)
                VALUES (43, 'First Collision', 'case@example.com', 'legacy-hash'),
                       (44, 'Second Collision', 'Case@example.com', 'legacy-hash')
                """).update();
        jdbc.sql("""
                INSERT INTO resume_master (id, user_id, s3_bucket, s3_key, filename, content_sha256)
                VALUES (42, 42, 'bucket', 'master.docx', 'master.docx', repeat('c', 64))
                """).update();
        jdbc.sql("""
                INSERT INTO resume_variant (id, master_id, job_id, model, prompt_version)
                VALUES (42, 42, 42, 'test', '1')
                """).update();
        jdbc.sql("INSERT INTO application (job_id, variant_id) VALUES (42, 42), (43, NULL)").update();
        jdbc.sql("""
                INSERT INTO ats_scan (job_id, variant_id, resume_ref, phase, total_score, scorer_version)
                VALUES (42, 42, 'VARIANT', 'AFTER', 60, 'v1'), (42, NULL, 'MASTER', 'BEFORE', 50, 'v1')
                """).update();

        flyway.target("latest").load().migrate();
        assertThat(jdbc.sql("SELECT count(*) FROM legacy_v9_application").query(Long.class).single()).isEqualTo(2);
        assertThat(jdbc.sql("SELECT count(*) FROM legacy_v9_ats_scan").query(Long.class).single()).isEqualTo(2);
        assertThat(jdbc.sql("SELECT user_id FROM application").query(Long.class).list()).containsExactly(42L);
        assertThat(jdbc.sql("SELECT user_id FROM ats_scan").query(Long.class).list()).containsExactly(42L);
        assertThat(jdbc.sql("SELECT count(*) FROM account_email_collision").query(Long.class).single()).isEqualTo(2);
        assertThat(jdbc.sql("SELECT count(*) FROM user_profile WHERE id IN (43, 44) AND password_hash IS NULL")
                .query(Long.class).single()).isEqualTo(2);
    }
}
