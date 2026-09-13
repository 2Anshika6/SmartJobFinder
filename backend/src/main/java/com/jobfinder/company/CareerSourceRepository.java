package com.jobfinder.company;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface CareerSourceRepository extends JpaRepository<CareerSource, Long> {

    List<CareerSource> findByCompanyId(Long companyId);

    List<CareerSource> findByScrapeStrategyNot(ScrapeStrategy strategy);
}
