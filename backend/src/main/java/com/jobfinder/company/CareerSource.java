package com.jobfinder.company;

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

import java.time.Instant;

/** Where and how a company's openings are fetched. Behaviour is chosen by vendor, never by company name. */
@Entity
@Table(name = "career_source")
@Getter
@Setter
@NoArgsConstructor
public class CareerSource {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "company_id")
    private Company company;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AtsVendor atsVendor;

    @Column(nullable = false)
    private String portalUrl;

    private String apiEndpoint;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ScrapeStrategy scrapeStrategy;

    private Instant verifiedAt;

    private Instant lastOkAt;

    @Column(nullable = false)
    private int consecutiveFailures;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private Instant createdAt;
}
