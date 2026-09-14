package com.jobfinder.company;

import com.jobfinder.config.CacheConfig;
import jakarta.validation.Valid;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Bulk import from the tracker arrives in Phase 3; this endpoint covers adding a company by hand. */
@RestController
@RequestMapping("/api/companies")
@RequiredArgsConstructor
public class CompanyController {

    private final CompanyRepository companyRepository;

    public record CompanyRequest(@NotBlank @Size(max = 200) String name, String tier, String hqLocation,
                                 String priority, String notes) {
    }

    public record CompanyResponse(Long id, String name, String tier, String hqLocation, String priority,
                                  String status) {

        static CompanyResponse from(Company c) {
            return new CompanyResponse(c.getId(), c.getName(), c.getTier(), c.getHqLocation(), c.getPriority(),
                    c.getStatus());
        }
    }

    @GetMapping
    @Transactional(readOnly = true)
    @Cacheable(CacheConfig.COMPANIES)
    public List<CompanyResponse> list() {
        return companyRepository.findAllByOrderByNameAsc().stream().map(CompanyResponse::from).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    @CacheEvict(cacheNames = CacheConfig.COMPANIES, allEntries = true)
    public CompanyResponse create(@Valid @RequestBody CompanyRequest request) {
        Company company = new Company();
        company.setName(request.name().strip());
        company.setTier(request.tier());
        company.setHqLocation(request.hqLocation());
        company.setPriority(request.priority());
        company.setNotes(request.notes());
        return CompanyResponse.from(companyRepository.saveAndFlush(company));
    }
}
