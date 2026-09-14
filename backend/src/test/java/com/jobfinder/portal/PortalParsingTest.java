package com.jobfinder.portal;

import com.jobfinder.company.AtsVendor;
import com.jobfinder.portal.VendorFingerprints.Detection;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PortalParsingTest {

    @Test
    void slugCandidatesDropNoiseWordsAndStayShort() {
        assertThat(SlugCandidates.of("Sarvam AI", 3)).containsExactly("sarvamai", "sarvam", "sarvam-ai");
        assertThat(SlugCandidates.of("Juspay Technologies Pvt Ltd", 2)).containsExactly("juspay", "juspaytechnologiespvtltd");
        assertThat(SlugCandidates.of("Dream11", 2)).containsExactly("dream11");
        assertThat(SlugCandidates.of("Café & Co", 2)).containsExactly("cafe", "cafeandco");
    }

    @Test
    void companyNamesMatchLoosely() {
        assertThat(SlugCandidates.sameCompany("Stripe", "Stripe, Inc.")).isTrue();
        assertThat(SlugCandidates.sameCompany("GitLab", "Gitlab")).isTrue();
        assertThat(SlugCandidates.sameCompany("CRED", "Credit Karma")).isTrue(); // loose on purpose: why humans review
        assertThat(SlugCandidates.sameCompany("Swiggy", "Zomato")).isFalse();
        assertThat(SlugCandidates.sameCompany("AB", "AB InBev")).isFalse(); // too short to judge
    }

    @Test
    void fingerprintsExtractVendorAndToken() {
        String html = """
                <a href="https://job-boards.greenhouse.io/stripe/jobs/123">Jobs</a>
                <script src="https://boards.greenhouse.io/embed/job_board/js?for=gitlab"></script>
                <iframe src="https://jobs.lever.co/cred?team=eng"></iframe>
                <a href="https://nutanix.wd5.myworkdayjobs.com/en-US/Nutanix_Careers/job/x">Apply</a>
                <a href="https://jobs.ashbyhq.com/hasura">Ashby</a>
                <a href="https://careers-acme.icims.com/jobs">iCIMS</a>
                <link href="https://boards.greenhouse.io/embed/job_app.css">
                """;

        assertThat(VendorFingerprints.detect(html)).containsExactly(
                new Detection(AtsVendor.GREENHOUSE, "stripe"),
                new Detection(AtsVendor.GREENHOUSE, "gitlab"),
                new Detection(AtsVendor.LEVER, "cred"),
                new Detection(AtsVendor.ASHBY, "hasura"),
                new Detection(AtsVendor.WORKDAY, "nutanix/wd5/Nutanix_Careers"),
                new Detection(AtsVendor.ICIMS, "careers-acme"));
    }

    @Test
    void robotsLongestMatchWinsAndAgentGroupOverridesWildcard() {
        RobotsRules rules = RobotsRules.parse("""
                User-agent: *
                Disallow: /careers/
                Allow: /careers/public/

                User-agent: SomeOtherBot
                Disallow: /
                """, "JobFit");
        assertThat(rules.allows("/careers/internal")).isFalse();
        assertThat(rules.allows("/careers/public/list")).isTrue();
        assertThat(rules.allows("/about")).isTrue();

        RobotsRules specific = RobotsRules.parse("""
                User-agent: *
                Disallow: /

                User-agent: jobfit
                Disallow: /private
                """, "JobFit");
        assertThat(specific.allows("/careers")).isTrue();
        assertThat(specific.allows("/private/x")).isFalse();

        assertThat(RobotsRules.parse("User-agent: *\nDisallow: /*.pdf$", "JobFit").allows("/files/a.pdf")).isFalse();
        assertThat(RobotsRules.parse("User-agent: *\nDisallow:", "JobFit").allows("/anything")).isTrue();
    }
}
