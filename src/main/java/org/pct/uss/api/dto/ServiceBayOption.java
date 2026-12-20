package org.pct.uss.api.dto;

import org.pct.uss.service.dto.AvailabilityResult;

public record ServiceBayOption(Long id, String name) {

    public static ServiceBayOption from(AvailabilityResult.ServiceBaySummary summary) {
        return new ServiceBayOption(summary.id(), summary.name());
    }
}
