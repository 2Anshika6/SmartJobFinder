package com.jobfinder.scrape;

import com.jobfinder.job.EmploymentType;
import com.jobfinder.job.RemoteType;

import java.util.Locale;

/**
 * Maps the free-text fields vendors actually return ("Full-time", "Remote - US") onto our enums. Only maps what
 * a vendor explicitly said; returns null rather than guessing, the same rule as skills — never invent structure
 * the source didn't state.
 */
final class VendorText {

    private VendorText() {
    }

    static EmploymentType employmentType(String text) {
        if (text == null) {
            return null;
        }
        String t = text.toLowerCase(Locale.ROOT);
        if (t.contains("intern")) return EmploymentType.INTERNSHIP;
        if (t.contains("part") && t.contains("time")) return EmploymentType.PART_TIME;
        if (t.contains("contract") || t.contains("freelance")) return EmploymentType.CONTRACT;
        if (t.contains("temp")) return EmploymentType.TEMPORARY;
        if (t.contains("full") && t.contains("time")) return EmploymentType.FULL_TIME;
        return null;
    }

    /** From an explicit workplace-type field (Lever's {@code workplaceType}) or free text mentioning it. */
    static RemoteType remoteType(String text) {
        if (text == null) {
            return null;
        }
        String t = text.toLowerCase(Locale.ROOT);
        if (t.contains("remote")) return RemoteType.REMOTE;
        if (t.contains("hybrid")) return RemoteType.HYBRID;
        if (t.contains("on-site") || t.contains("onsite") || t.contains("office")) return RemoteType.ONSITE;
        return null;
    }
}
