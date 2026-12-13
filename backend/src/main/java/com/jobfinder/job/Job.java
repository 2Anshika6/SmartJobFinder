package com.jobfinder.job;

import com.jobfinder.company.Company;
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

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "job")
@Getter
@Setter
@NoArgsConstructor
public class Job {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "company_id")
    private Company company;

    /** The portal's own id for the posting, when it has one. */
    private String externalId;

    @Column(nullable = false, length = 300)
    private String title;

    private String location;

    @Enumerated(EnumType.STRING)
    private RemoteType remoteType;

    @Enumerated(EnumType.STRING)
    private EmploymentType employmentType;

    private Instant postedAt;

    private String applyUrl;

    @Column(nullable = false)
    private String jdRaw;

    /** {@link JdHasher#hash} of {@link #jdRaw}; unique per company, so redelivered events cannot duplicate a job. */
    @Column(nullable = false, length = 64)
    private String jdHash;

    private Instant jdExtractionRetryAt;

    @Column(length = 16)
    private String jdExtractionMode;

    private Short minYoe;

    private Short maxYoe;

    private String roleFamily;

    /** Short paraphrases of day-to-day duties, from Phase 6 extraction. Used for Phase 8a's responsibility-
     *  overlap sub-score. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(nullable = false)
    private List<String> responsibilities = new ArrayList<>();

    @Column(nullable = false, updatable = false)
    private Instant firstSeenAt = Instant.now();

    @Column(nullable = false)
    private Instant lastSeenAt = Instant.now();

    @Column(name = "is_open", nullable = false)
    private boolean open = true;
}
