package org.pct.uss.api.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.OffsetDateTime;

public record BookingRequest(
        @NotNull @Positive Long vehicleId,
        @NotNull @Positive Long serviceTypeId,
        @NotNull @Positive Long dealershipId,
        @NotNull OffsetDateTime startTime
) {
}
