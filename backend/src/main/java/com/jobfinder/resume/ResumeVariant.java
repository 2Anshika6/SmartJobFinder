package com.jobfinder.resume;

import com.jobfinder.job.Job;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Map;

/** A resume tailored to one job. Only usable once the claim guard has PASSED it. */
@Entity
@Table(name = "resume_variant")
@Getter
@Setter
@NoArgsConstructor
public class ResumeVariant {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "master_id")
    private ResumeMaster master;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "job_id")
    private Job job;

    /** Null until the tailored file has been written to S3. */
    @Column(name = "s3_key")
    private String s3Key;

    @Column(name = "s3_version_id")
    private String s3VersionId;

    @Column(nullable = false, length = 50)
    private String model;

    @Column(nullable = false, length = 20)
    private String promptVersion;

    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> diffJson;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ClaimGuardStatus claimGuardStatus = ClaimGuardStatus.PENDING;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private Instant createdAt;
}
