package org.pct.uss.service.dto;

import java.util.List;

public record AvailabilityResult(
        boolean available,
        int requiredDurationMinutes,
        List<TechnicianSummary> availableTechnicians,
        List<ServiceBaySummary> availableServiceBays
) {

    public record TechnicianSummary(Long id, String fullName) {
    }

    public record ServiceBaySummary(Long id, String name) {
    }
}
