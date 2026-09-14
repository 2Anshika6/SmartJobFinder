package com.jobfinder.portal;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.net.URI;
import java.util.List;

/**
 * @param greenhouseApi          base of the Greenhouse Job Board API
 * @param leverApi               base of the Lever Postings API
 * @param ashbyApi               base of the Ashby Job Posting API
 * @param smartrecruitersApi     base of the SmartRecruiters Posting API
 * @param careersUrlTemplates    company careers pages to fingerprint, {slug} is replaced; tried in order
 * @param apiRequestsPerSecond   per-host budget for vendor APIs built for programmatic access
 * @param siteRequestsPerSecond  per-host budget for company websites, deliberately low
 * @param userAgent              identifies the tool honestly; no personal contact details by default
 * @param allowPrivateAddresses  only for tests: permits loopback/private targets that are otherwise refused
 * @param maxSlugCandidates      how many slug spellings to try per company
 */
@ConfigurationProperties(prefix = "jobfit.portal")
public record PortalProperties(
        @DefaultValue("https://boards-api.greenhouse.io") URI greenhouseApi,
        @DefaultValue("https://api.lever.co") URI leverApi,
        @DefaultValue("https://api.ashbyhq.com") URI ashbyApi,
        @DefaultValue("https://api.smartrecruiters.com") URI smartrecruitersApi,
        @DefaultValue({"https://{slug}.com/careers", "https://careers.{slug}.com", "https://{slug}.io/careers",
                "https://{slug}.in/careers"}) List<String> careersUrlTemplates,
        @DefaultValue("2") double apiRequestsPerSecond,
        @DefaultValue("0.5") double siteRequestsPerSecond,
        @DefaultValue("JobFit/0.1 (personal job-search tool; reads public job boards)") String userAgent,
        @DefaultValue("false") boolean allowPrivateAddresses,
        @DefaultValue("2") int maxSlugCandidates) {
}
