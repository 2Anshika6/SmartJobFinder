package com.jobfinder.job;

import com.jobfinder.company.Company;
import com.jobfinder.company.CompanyRepository;
import com.jobfinder.job.JobDtos.CreateJobRequest;
import com.jobfinder.job.JobDtos.CreateJobResult;
import com.jobfinder.job.JobDtos.JobDetail;
import com.jobfinder.job.JobDtos.JobSummary;
import com.jobfinder.job.JobDtos.SkillView;
import com.jobfinder.config.CacheConfig;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class JobService {

    private final JobRepository jobRepository;
    private final JobTechRepository jobTechRepository;
    private final CompanyRepository companyRepository;

    @Cacheable(CacheConfig.JOBS_OPEN)
    public List<JobSummary> listOpen() {
        return jobRepository.findByOpenTrueOrderByLastSeenAtDesc().stream().map(JobSummary::from).toList();
    }

    public Optional<JobDetail> get(Long id) {
        return jobRepository.findWithCompanyById(id).map(this::toDetail);
    }

    /** Idempotent on (company, JD content): re-submitting the same description returns the existing job. */
    @Transactional
    @CacheEvict(cacheNames = CacheConfig.JOBS_OPEN, allEntries = true)
    public CreateJobResult createManual(CreateJobRequest request) {
        if (request.minYoe() != null && request.maxYoe() != null && request.minYoe() > request.maxYoe()) {
            throw new IllegalArgumentException("minYoe must not exceed maxYoe");
        }
        Company company = companyRepository.findById(request.companyId())
                .orElseThrow(() -> new EntityNotFoundException("Company " + request.companyId() + " not found"));
        String jdHash = JdHasher.hash(request.jdRaw());

        Optional<Job> existing = jobRepository.findByCompanyIdAndJdHash(company.getId(), jdHash);
        if (existing.isPresent()) {
            return new CreateJobResult(toDetail(existing.get()), false);
        }

        Job job = new Job();
        job.setCompany(company);
        job.setTitle(request.title().strip());
        job.setLocation(request.location());
        job.setRemoteType(request.remoteType());
        job.setEmploymentType(request.employmentType());
        job.setApplyUrl(request.applyUrl());
        job.setJdRaw(request.jdRaw());
        job.setJdHash(jdHash);
        job.setMinYoe(request.minYoe());
        job.setMaxYoe(request.maxYoe());
        return new CreateJobResult(toDetail(jobRepository.saveAndFlush(job)), true);
    }

    private JobDetail toDetail(Job job) {
        List<SkillView> skills = jobTechRepository.findByJobIdOrderByRequirementAscSkillAsc(job.getId()).stream()
                .map(SkillView::from)
                .toList();
        return new JobDetail(JobSummary.from(job), job.getEmploymentType(), job.getMinYoe(), job.getMaxYoe(),
                job.getJdRaw(), job.isOpen(), skills);
    }
}
