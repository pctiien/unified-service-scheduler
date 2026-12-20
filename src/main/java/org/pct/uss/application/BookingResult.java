package org.pct.uss.application;

import java.time.LocalDateTime;
import org.pct.uss.domain.AppointmentStatus;

public record BookingResult(
        Long id,
        Long customerId,
        Long vehicleId,
        Long dealershipId,
        Long serviceTypeId,
        Long technicianId,
        Long serviceBayId,
        LocalDateTime startTime,
        LocalDateTime endTime,
        AppointmentStatus status
) {
}
