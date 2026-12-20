package org.pct.uss.api.dto;

import java.util.List;
import org.pct.uss.application.AvailabilityResult;

public record AvailabilityResponse(
        boolean available,
        int requiredDurationMinutes,
        List<TechnicianOption> availableTechnicians,
        List<ServiceBayOption> availableServiceBays
) {

    public static AvailabilityResponse from(AvailabilityResult result) {
        return new AvailabilityResponse(
                result.available(),
                result.requiredDurationMinutes(),
                result.availableTechnicians().stream().map(TechnicianOption::from).toList(),
                result.availableServiceBays().stream().map(ServiceBayOption::from).toList()
        );
    }
}
