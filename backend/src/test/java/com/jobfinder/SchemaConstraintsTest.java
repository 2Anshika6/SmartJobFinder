package com.jobfinder;

import com.jobfinder.ats.AtsScan;
import com.jobfinder.ats.AtsScanRepository;
import com.jobfinder.ats.ResumeRef;
import com.jobfinder.ats.ScanPhase;
import com.jobfinder.company.Company;
import com.jobfinder.company.CompanyRepository;
import com.jobfinder.job.JdHasher;
import com.jobfinder.job.Job;
import com.jobfinder.job.JobRepository;
import com.jobfinder.match.JobMatch;
import com.jobfinder.match.JobMatchRepository;
import com.jobfinder.match.Recommendation;
import com.jobfinder.outbox.OutboxEvent;
import com.jobfinder.outbox.OutboxEventRepository;
import com.jobfinder.profile.UserProfile;
import com.jobfinder.profile.UserProfileRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The guarantees the event pipeline will rely on, proven against the real schema. Each test rolls back. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(PostgresTestConfiguration.class)
class SchemaConstraintsTest {

    @Autowired CompanyRepository companies;
    @Autowired JobRepository jobs;
    @Autowired UserProfileRepository users;
    @Autowired JobMatchRepository matches;
    @Autowired AtsScanRepository atsScans;
    @Autowired OutboxEventRepository outbox;
    @Autowired EntityManager em;

    @Test
    void sameJdForSameCompanyIsRejected() {
        Company acme = company("Acme");
        jobs.saveAndFlush(job(acme, "Backend Engineer", "Build APIs in Java and Kafka."));

        // Different whitespace and case: still the same JD, so still a duplicate.
        assertThatThrownBy(() -> jobs.saveAndFlush(job(acme, "Backend Engineer", "  build APIs in java\nand KAFKA. ")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void sameJdAtDifferentCompaniesIsAllowed() {
        jobs.saveAndFlush(job(company("Acme"), "SRE", "Run Kubernetes."));
        jobs.saveAndFlush(job(company("Globex"), "SRE", "Run Kubernetes."));

        assertThat(jobs.findByOpenTrueOrderByLastSeenAtDesc()).filteredOn(j -> j.getTitle().equals("SRE")).hasSize(2);
    }

    @Test
    void jsonbAndTextArraysRoundTrip() {
        Job job = jobs.saveAndFlush(job(company("Acme"), "Platform Engineer", "Java, Kafka, Redis."));
        UserProfile user = new UserProfile();
        user.setName("Test User");
        user.setEmail("test@example.com");
        user.setTargetRoles(List.of("Backend Engineer"));
        users.saveAndFlush(user);

        JobMatch match = new JobMatch();
        match.setJob(job);
        match.setUser(user);
        match.setFitScore(new BigDecimal("82.50"));
        match.setSubscoresJson(Map.of("requiredSkills", 0.9, "experience", 0.7));
        match.setMatchedSkills(List.of("java", "kafka"));
        match.setMissingSkills(List.of("redis"));
        match.setRecommendation(Recommendation.STRONG_FIT);
        match.setScorerVersion("fit-v1");
        Long id = matches.saveAndFlush(match).getId();
        em.clear();

        JobMatch loaded = matches.findById(id).orElseThrow();
        assertThat(loaded.getMatchedSkills()).containsExactly("java", "kafka");
        assertThat(loaded.getMissingSkills()).containsExactly("redis");
        assertThat(loaded.getPartialSkills()).isEmpty();
        assertThat(loaded.getSubscoresJson()).containsEntry("requiredSkills", 0.9);
        assertThat(loaded.getFitScore()).isEqualByComparingTo("82.50");
    }

    @Test
    void variantScanWithoutVariantIsRejectedByCheckConstraint() {
        Job job = jobs.saveAndFlush(job(company("Acme"), "Data Engineer", "Spark and Airflow."));
        AtsScan scan = new AtsScan();
        scan.setJob(job);
        scan.setResumeRef(ResumeRef.VARIANT);
        scan.setPhase(ScanPhase.AFTER);
        scan.setTotalScore(new BigDecimal("71.00"));
        scan.setScorerVersion("ats-v1");

        assertThatThrownBy(() -> atsScans.saveAndFlush(scan)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void relayOnlySeesUnpublishedEventsInOrder() {
        OutboxEvent first = outboxEvent("1");
        OutboxEvent published = outboxEvent("2");
        published.setPublishedAt(Instant.now());
        OutboxEvent third = outboxEvent("3");
        outbox.saveAllAndFlush(List.of(first, published, third));
        em.clear();

        // Filtered to this test's rows: the database is shared with other test contexts.
        List<OutboxEvent> pending = outbox.findTop100ByPublishedAtIsNullOrderByIdAsc().stream()
                .filter(e -> e.getAggregateType().equals("schema-test")).toList();
        assertThat(pending).extracting(OutboxEvent::getAggregateId).containsExactly("1", "3");
        assertThat(pending.get(0).getPayloadJson()).contains("\"companyId\"");
        assertThat(pending.get(0).getEventId()).isNotNull();
    }

    private Company company(String name) {
        Company c = new Company();
        c.setName(name);
        return companies.saveAndFlush(c);
    }

    private static Job job(Company company, String title, String jd) {
        Job j = new Job();
        j.setCompany(company);
        j.setTitle(title);
        j.setJdRaw(jd);
        j.setJdHash(JdHasher.hash(jd));
        return j;
    }

    private static OutboxEvent outboxEvent(String aggregateId) {
        OutboxEvent e = new OutboxEvent();
        e.setAggregateType("schema-test");
        e.setAggregateId(aggregateId);
        e.setTopic("schema.test.unused");
        e.setEventKey(aggregateId);
        e.setPayloadJson("{\"schemaVersion\": 1, \"companyId\": " + aggregateId + "}");
        return e;
    }
}
