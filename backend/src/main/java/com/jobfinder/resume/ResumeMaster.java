package com.jobfinder.resume;

import com.jobfinder.profile.UserProfile;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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
import java.util.Locale;
import java.util.Map;

/** The user's original resume. The file stays in S3; only its coordinates and parsed content are stored. */
@Entity
@Table(name = "resume_master")
@Getter
@Setter
@NoArgsConstructor
public class ResumeMaster {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id")
    private UserProfile user;

    // Explicit names: the naming strategy only splits lower->Upper, so s3Bucket would map to "s3bucket".
    @Column(name = "s3_bucket", nullable = false, length = 63)
    private String s3Bucket;

    @Column(name = "s3_key", nullable = false)
    private String s3Key;

    @Column(name = "s3_version_id")
    private String s3VersionId;

    @Column(nullable = false)
    private String filename;

    @Column(nullable = false, length = 64)
    private String contentSha256;

    private String parsedText;

    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> parsedJson;

    @Column(nullable = false)
    private Instant uploadedAt = Instant.now();

    boolean supportsTailoring() {
        return s3Key.toLowerCase(Locale.ROOT).endsWith(".docx");
    }
}
