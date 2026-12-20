package org.pct.uss.api.dto;

import java.time.Instant;
import java.time.ZoneOffset;
import org.pct.uss.application.BookingResult;

public record AppointmentResponse(
        Long id,
        Long customerId,
        Long vehicleId,
        Long dealershipId,
        Long serviceTypeId,
        Long technicianId,
        Long serviceBayId,
        Instant startTime,
        Instant endTime,
        String status
) {

    public static AppointmentResponse from(BookingResult result) {
        return new AppointmentResponse(
                result.id(),
                result.customerId(),
                result.vehicleId(),
                result.dealershipId(),
                result.serviceTypeId(),
                result.technicianId(),
                result.serviceBayId(),
                result.startTime().toInstant(ZoneOffset.UTC),
                result.endTime().toInstant(ZoneOffset.UTC),
                result.status().name()
        );
    }
}
