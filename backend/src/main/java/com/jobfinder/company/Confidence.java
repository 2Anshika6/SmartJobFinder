package com.jobfinder.company;

public enum Confidence {
    /** The company's own site links to it, or the vendor reports the same company name. */
    HIGH,
    /** A board exists under the company's slug with open jobs, but the vendor exposes no name to confirm it. */
    MEDIUM,
    /** Something exists under the slug but does not look like this company (name mismatch or no jobs). */
    LOW
}
