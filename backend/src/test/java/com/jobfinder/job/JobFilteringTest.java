package com.jobfinder.job;

import com.jobfinder.TestcontainersConfiguration;
import com.jobfinder.company.Company;
import com.jobfinder.company.CompanyRepository;
import com.jobfinder.job.JobDtos.CreateJobRequest;
import com.jobfinder.profile.ProfileTestSupport;
import com.jobfinder.profile.UserProfileRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 5: pure-SQL filtering, no LLM involved. Role family by title regex minus common false positives, and an
 * experience ceiling with +1 slack. Titles are unique per test run so this never depends on what other tests left
 * in the shared table.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class JobFilteringTest {

    @Autowired JobService jobService;
    @Autowired CompanyRepository companies;
    @Autowired UserProfileRepository userProfiles;

    @Test
    void roleFilterKeepsEngineeringTitlesAndDropsFalsePositives() {
        String tag = UUID.randomUUID().toString();
        long companyId = company("Filter Test Co " + tag).getId();

        long backend = create(companyId, "Backend Engineer " + tag, null, null);
        long sre = create(companyId, "SRE " + tag, null, null);
        long salesEngineer = create(companyId, "Sales Engineer " + tag, null, null);
        long productManager = create(companyId, "Product Manager " + tag, null, null);

        long viewer = ProfileTestSupport.create(userProfiles, "Filter Viewer " + tag).getId();
        List<Long> filtered = jobService.listFiltered(true, null, viewer).stream().map(JobDtos.JobSummary::id).toList();
        assertThat(filtered).contains(backend, sre).doesNotContain(salesEngineer, productManager);

        List<Long> unfiltered = jobService.listFiltered(false, null, viewer).stream().map(JobDtos.JobSummary::id).toList();
        assertThat(unfiltered).contains(backend, sre, salesEngineer, productManager);
    }

    @Test
    void dismissingAJobHidesItOnlyFromThatUserAndOnlyUntilUndone() {
        String tag = UUID.randomUUID().toString();
        long companyId = company("Dismiss Test Co " + tag).getId();
        long job = create(companyId, "Backend Engineer Dismiss " + tag, null, null);
        long dismisser = ProfileTestSupport.create(userProfiles, "Dismisser " + tag).getId();
        long otherUser = ProfileTestSupport.create(userProfiles, "Other User " + tag).getId();

        jobService.dismiss(job, dismisser);

        assertThat(jobService.listFiltered(true, null, dismisser).stream().map(JobDtos.JobSummary::id))
                .doesNotContain(job);
        assertThat(jobService.listFiltered(true, null, otherUser).stream().map(JobDtos.JobSummary::id))
                .contains(job);

        jobService.undismiss(job, dismisser);
        assertThat(jobService.listFiltered(true, null, dismisser).stream().map(JobDtos.JobSummary::id))
                .contains(job);
    }

    @Test
    void experienceFilterAllowsOneYearOfSlackAndNeverExcludesUnknownYoe() {
        String tag = UUID.randomUUID().toString();
        long companyId = company("YoE Test Co " + tag).getId();

        long needsTwo = create(companyId, "Platform Engineer Two " + tag, (short) 2, (short) 4);
        long needsFive = create(companyId, "Platform Engineer Five " + tag, (short) 5, (short) 8);
        long needsUnknown = create(companyId, "Platform Engineer Unknown " + tag, null, null);

        long viewer = ProfileTestSupport.create(userProfiles, "YoE Viewer " + tag).getId();
        // userYoe=3 -> ceiling is 4 (3+1 slack): the 2-4 role and the unscored role pass, the 5-8 role doesn't.
        List<Long> ids = jobService.listFiltered(true, 3, viewer).stream().map(JobDtos.JobSummary::id).toList();
        assertThat(ids).contains(needsTwo, needsUnknown).doesNotContain(needsFive);
    }

    private Company company(String name) {
        Company c = new Company();
        c.setName(name);
        return companies.saveAndFlush(c);
    }

    private long create(long companyId, String title, Short minYoe, Short maxYoe) {
        var result = jobService.createManual(new CreateJobRequest(companyId, title, "Remote", RemoteType.REMOTE,
                EmploymentType.FULL_TIME, "https://example.com/apply", "JD for " + title, minYoe, maxYoe));
        return result.job().summary().id();
    }
}
