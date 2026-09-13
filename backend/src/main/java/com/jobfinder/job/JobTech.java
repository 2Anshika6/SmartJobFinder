package com.jobfinder.job;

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

import java.math.BigDecimal;

/** One skill extracted from a job description, with the JD text that justifies it. */
@Entity
@Table(name = "job_tech")
@Getter
@Setter
@NoArgsConstructor
public class JobTech {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "job_id")
    private Job job;

    @Column(nullable = false, length = 100)
    private String skill;

    private String category;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private RequirementLevel requirement;

    /** 0.00 – 1.00. */
    private BigDecimal confidence;

    private String evidenceSpan;
}
