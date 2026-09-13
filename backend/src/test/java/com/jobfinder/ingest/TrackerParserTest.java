package com.jobfinder.ingest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TrackerParserTest {

    private final TrackerParser parser = new TrackerParser();

    @TempDir
    Path dir;

    @Test
    void readsUrlsFromHyperlinksNotCellText() throws Exception {
        Path file = new TrackerWorkbookFixture()
                .company("Microsoft", "Tier 1", "https://www.google.com/search?q=Microsoft%20careers%20page")
                .writeTo(dir.resolve("t.xlsx"));

        TrackerRow row = parser.parse(file).rows().get(0);

        assertThat(row.name()).isEqualTo("Microsoft");
        assertThat(row.sourceRow()).isEqualTo(6);
        assertThat(row.careersUrl()).isEqualTo("https://www.google.com/search?q=Microsoft%20careers%20page");
        assertThat(row.linkedinSearchUrl()).startsWith("https://www.linkedin.com/");
        assertThat(row.tier()).isEqualTo("Tier 1");
        assertThat(row.hqLocation()).isEqualTo("Bengaluru");
        assertThat(row.status()).isEqualTo("Not Started");
    }

    @Test
    void skipsBlankRowsAndCaseInsensitiveDuplicatesWithWarnings() throws Exception {
        Path file = new TrackerWorkbookFixture()
                .company("Stripe", "Tier 5", "https://stripe.com/jobs")
                .blankRow()
                .company("  STRIPE ", "Tier 5", null)
                .company("GitLab", "Tier 5", null)
                .writeTo(dir.resolve("t.xlsx"));

        TrackerParser.Result result = parser.parse(file);

        assertThat(result.rows()).extracting(TrackerRow::name).containsExactly("Stripe", "GitLab");
        assertThat(result.warnings()).singleElement().asString().contains("Row 8", "duplicate");
    }

    @Test
    void acceptsHyperlinkFormulasButRejectsNonHttpSchemes() throws Exception {
        Path file = new TrackerWorkbookFixture()
                .formulaLinkCompany("Hasura", "https://hasura.io/careers")
                .company("Evil Corp", "Tier 4", "file:///C:/Windows/System32/drivers/etc/hosts")
                .writeTo(dir.resolve("t.xlsx"));

        TrackerParser.Result result = parser.parse(file);

        assertThat(result.rows().get(0).careersUrl()).isEqualTo("https://hasura.io/careers");
        assertThat(result.rows().get(1).careersUrl()).isNull();
        assertThat(result.warnings()).anyMatch(w -> w.contains("non-http"));
    }

    @Test
    void rejectsFilesThatAreNotTrackers() throws Exception {
        Path notXlsx = Files.writeString(dir.resolve("fake.xlsx"), "hello");
        assertThatThrownBy(() -> parser.parse(notXlsx)).isInstanceOf(TrackerFormatException.class);

        Path noTrackerSheet = dir.resolve("other.xlsx");
        try (var wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook(); var out = Files.newOutputStream(noTrackerSheet)) {
            wb.createSheet("Budget");
            wb.write(out);
        }
        assertThatThrownBy(() -> parser.parse(noTrackerSheet))
                .isInstanceOf(TrackerFormatException.class)
                .hasMessageContaining("Company Tracker");
    }
}
