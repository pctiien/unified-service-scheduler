package org.pct.uss.application;

import java.time.OffsetDateTime;

public record BookingCommand(
        Long vehicleId,
        Long serviceTypeId,
        Long dealershipId,
        OffsetDateTime startTime
) {
}
