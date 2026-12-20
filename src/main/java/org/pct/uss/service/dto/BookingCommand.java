package org.pct.uss.service.dto;

import java.time.OffsetDateTime;

public record BookingCommand(
        Long vehicleId,
        Long serviceTypeId,
        Long dealershipId,
        OffsetDateTime startTime
) {
}
