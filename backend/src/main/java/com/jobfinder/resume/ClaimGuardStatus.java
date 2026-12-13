package com.jobfinder.resume;

public enum ClaimGuardStatus {
    PENDING,
    /** Every claim in the tailored resume exists in the master resume or the user's approved skills. */
    PASSED,
    /** The tailored resume asserted something the user cannot evidence; it is never offered for download. */
    REJECTED,
    FAILED
}
