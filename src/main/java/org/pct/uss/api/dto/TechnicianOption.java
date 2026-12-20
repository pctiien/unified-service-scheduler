package org.pct.uss.api.dto;

import org.pct.uss.service.dto.AvailabilityResult;

public record TechnicianOption(Long id, String fullName) {

    public static TechnicianOption from(AvailabilityResult.TechnicianSummary summary) {
        return new TechnicianOption(summary.id(), summary.fullName());
    }
}
