package com.jobfinder.company;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Set;

public interface CareerSourceRepository extends JpaRepository<CareerSource, Long> {

    List<CareerSource> findByCompanyId(Long companyId);

    boolean existsByCompanyIdAndPortalUrl(Long companyId, String portalUrl);

    @EntityGraph(attributePaths = "company")
    List<CareerSource> findAllByOrderByCompanyNameAscIdAsc();

    @EntityGraph(attributePaths = "company")
    List<CareerSource> findByReviewStatusOrderByCompanyNameAscIdAsc(ReviewStatus status);

    /** What scrapers may use. */
    @EntityGraph(attributePaths = "company")
    List<CareerSource> findByReviewStatusAndScrapeStrategyNot(ReviewStatus status, ScrapeStrategy strategy);

    @Query("select distinct cs.company.id from CareerSource cs")
    Set<Long> findCompanyIdsWithAnySource();

    @Query("select distinct cs.company.id from CareerSource cs where cs.reviewStatus = com.jobfinder.company.ReviewStatus.APPROVED")
    Set<Long> findCompanyIdsWithApprovedSource();
}
