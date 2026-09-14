package com.jobfinder.ingest;

import com.jobfinder.company.Company;
import com.jobfinder.company.CompanyRepository;
import com.jobfinder.config.CacheConfig;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Upserts tracker rows into {@code company}, keyed on the case-insensitive name. Only fields that actually changed
 * are written, so re-importing an unchanged tracker issues zero UPDATEs. Companies missing from the tracker are
 * left alone: they may have been added by hand.
 */
@Component
@RequiredArgsConstructor
public class TrackerImporter {

    public record Stats(int created, int updated, int unchanged) {
    }

    private final CompanyRepository companyRepository;

    @Transactional
    @CacheEvict(cacheNames = CacheConfig.COMPANIES, allEntries = true)
    public Stats upsert(List<TrackerRow> rows) {
        Map<String, Company> existing = companyRepository.findAll().stream()
                .collect(Collectors.toMap(c -> key(c.getName()), Function.identity(), (a, b) -> a));
        int created = 0;
        int updated = 0;
        int unchanged = 0;
        for (TrackerRow row : rows) {
            Company company = existing.get(key(row.name()));
            if (company == null) {
                company = new Company();
                apply(company, row);
                companyRepository.save(company);
                existing.put(key(row.name()), company);
                created++;
            } else if (apply(company, row)) {
                updated++;
            } else {
                unchanged++;
            }
        }
        return new Stats(created, updated, unchanged);
    }

    /** Copies tracker values onto the entity and reports whether anything differed. */
    private static boolean apply(Company c, TrackerRow r) {
        boolean changed = false;
        changed |= set(c.getName(), r.name(), c::setName);
        changed |= set(c.getTier(), r.tier(), c::setTier);
        changed |= set(c.getHqLocation(), r.hqLocation(), c::setHqLocation);
        changed |= set(c.getWhyTarget(), r.whyTarget(), c::setWhyTarget);
        changed |= set(c.getLinkedinSearchUrl(), r.linkedinSearchUrl(), c::setLinkedinSearchUrl);
        changed |= set(c.getTrackerCareersUrl(), r.careersUrl(), c::setTrackerCareersUrl);
        changed |= set(c.getPriority(), r.priority(), c::setPriority);
        changed |= set(c.getStatus(), r.status(), c::setStatus);
        changed |= set(c.getNotes(), r.notes(), c::setNotes);
        changed |= set(c.getSourceRow(), r.sourceRow(), c::setSourceRow);
        return changed;
    }

    private static <T> boolean set(T current, T incoming, java.util.function.Consumer<T> setter) {
        if (Objects.equals(current, incoming)) {
            return false;
        }
        setter.accept(incoming);
        return true;
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }
}
