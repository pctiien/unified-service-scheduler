package org.pct.uss.service.dto;

import java.time.OffsetDateTime;
import org.pct.uss.service.IdempotentCommand;

public record BookingCommand(
        Long vehicleId,
        Long serviceTypeId,
        Long dealershipId,
        OffsetDateTime startTime,
        String idempotencyKey
) implements IdempotentCommand {
}
