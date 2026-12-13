package com.jobfinder.resume;

import com.jobfinder.s3.S3Service;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class PendingResumeUploads {
    private final JdbcClient jdbc;
    private final S3Service s3;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void reserve(String key) {
        jdbc.sql("INSERT INTO pending_resume_upload (object_key) VALUES (:key)").param("key", key).update();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(String key) {
        jdbc.sql("SELECT object_key FROM pending_resume_upload WHERE object_key = :key FOR UPDATE")
                .param("key", key).query(String.class).single();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void complete(String key) {
        jdbc.sql("DELETE FROM pending_resume_upload WHERE object_key = :key").param("key", key).update();
    }

    @Scheduled(fixedDelayString = "${jobfit.s3.upload-recovery-delay-ms:60000}")
    @Transactional
    public void purgeAbandoned() {
        var keys = jdbc.sql("""
                SELECT object_key FROM pending_resume_upload WHERE expires_at <= now()
                ORDER BY expires_at LIMIT 20 FOR UPDATE SKIP LOCKED
                """).query(String.class).list();
        for (String key : keys) {
            try {
                s3.deleteAbandonedUpload(key);
                complete(key);
            } catch (RuntimeException e) {
                log.warn("Could not clean up a pending resume upload; cleanup will retry: {}",
                        e.getClass().getSimpleName());
            }
        }
    }
}
