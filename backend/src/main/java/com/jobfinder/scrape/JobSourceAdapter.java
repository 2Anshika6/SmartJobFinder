package com.jobfinder.scrape;

import com.jobfinder.company.AtsVendor;
import com.jobfinder.company.CareerSource;

import java.util.List;

/**
 * Fetches open postings for one {@link CareerSource}. One implementation per ATS vendor, selected at runtime by
 * {@link CareerSource#getAtsVendor()} — never by company name. Adding company #51 is a DB row; adding vendor #7
 * is one new class registered here.
 */
public interface JobSourceAdapter {
    record BoardSnapshot(List<RawJob> jobs, boolean complete) {
    }

    AtsVendor vendor();

    /** Fetches the available postings; a failed fetch can throw to the scraper circuit breaker. */
    List<RawJob> fetch(CareerSource source);

    /** True for feeds whose validated response represents the whole public board. */
    default boolean returnsCompleteBoard() {
        return false;
    }

    default BoardSnapshot fetchSnapshot(CareerSource source) {
        return new BoardSnapshot(fetch(source), returnsCompleteBoard());
    }
}
