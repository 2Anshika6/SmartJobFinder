package com.jobfinder.ats;

import com.jobfinder.job.Job;
import com.jobfinder.resume.ResumeVariant;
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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * How an ATS would parse and rank a resume document against a JD. BEFORE scans the master, AFTER scans a
 * variant; the delta between them is the value of tailoring.
 */
@Entity
@Table(name = "ats_scan")
@Getter
@Setter
@NoArgsConstructor
public class AtsScan {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "job_id")
    private Job job;

    /** Whose scan this is — plain id, not a relation, matching job_match/user_skill's convention. Two accounts
     *  can scan the same job's master resume without colliding. */
    @Column(nullable = false)
    private Long userId;

    private Long masterId;

    @Column(length = 64)
    private String jdHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ResumeRef resumeRef;

    /** Required when {@link #resumeRef} is VARIANT, forbidden when MASTER (enforced by a DB CHECK). */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "variant_id")
    private ResumeVariant variant;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ScanPhase phase;

    /** 0.00 – 100.00. */
    @Column(nullable = false)
    private BigDecimal totalScore;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private Map<String, Object> subscoresJson = new HashMap<>();

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(nullable = false)
    private List<String> missingKeywords = new ArrayList<>();

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(nullable = false)
    private List<String> warnings = new ArrayList<>();

    @Column(nullable = false, length = 20)
    private String scorerVersion;

    @Column(nullable = false)
    private Instant scannedAt = Instant.now();
}
