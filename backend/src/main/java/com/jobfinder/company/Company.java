package com.jobfinder.company;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;

@Entity
@Table(name = "company")
@Getter
@Setter
@NoArgsConstructor
public class Company {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Unique ignoring case (index uq_company_name_ci). */
    @Column(nullable = false, length = 200)
    private String name;

    private String tier;

    private String hqLocation;

    private String whyTarget;

    private String priority;

    private String status;

    private String linkedinSearchUrl;

    /** Link as written in the tracker; often a Google search, resolved into a {@link CareerSource}. */
    private String trackerCareersUrl;

    /** Spreadsheet row this company was imported from, for traceability back to the tracker. */
    private Integer sourceRow;

    private String notes;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(nullable = false)
    private Instant updatedAt;
}
