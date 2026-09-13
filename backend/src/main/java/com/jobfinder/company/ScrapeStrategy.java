package com.jobfinder.company;

public enum ScrapeStrategy {
    /** Public JSON API (e.g. Greenhouse, Lever, Ashby job boards). */
    API,
    /** Public JSON endpoint that needs a POST body (e.g. Workday). */
    JSON_POST,
    /** Static HTML parsing. */
    HTML,
    /** Browser rendering for JS-only pages, where automated access is permitted. */
    HEADLESS,
    /** No permitted automated access: jobs are added by the user. */
    MANUAL
}
