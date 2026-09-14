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

    AtsVendor vendor();

    /** Never throws for a remote failure (timeout, 4xx, unparsable body) — returns an empty list and lets the
     *  caller record {@code consecutiveFailures}. Only bugs in this code should throw. */
    List<RawJob> fetch(CareerSource source);
}
