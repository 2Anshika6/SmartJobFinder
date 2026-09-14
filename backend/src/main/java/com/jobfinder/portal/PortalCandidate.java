package com.jobfinder.portal;

import com.jobfinder.company.AtsVendor;
import com.jobfinder.company.Confidence;
import com.jobfinder.company.ScrapeStrategy;

/** A proposed career source, before a human reviews it. */
public record PortalCandidate(
        AtsVendor vendor,
        String boardToken,
        String portalUrl,
        String apiEndpoint,
        ScrapeStrategy strategy,
        Confidence confidence,
        String evidence) {

    PortalCandidate withConfidence(Confidence newConfidence, String extraEvidence) {
        return new PortalCandidate(vendor, boardToken, portalUrl, apiEndpoint, strategy, newConfidence,
                evidence + "; " + extraEvidence);
    }
}
