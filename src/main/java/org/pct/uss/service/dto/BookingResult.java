package org.pct.uss.service.dto;

import java.time.LocalDateTime;
import org.pct.uss.domain.AppointmentStatus;
import org.pct.uss.domain.model.Appointment;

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

    public static BookingResult from(Appointment appointment) {
        return new BookingResult(
                appointment.getId(),
                appointment.getCustomer().getId(),
                appointment.getVehicle().getId(),
                appointment.getDealership().getId(),
                appointment.getServiceType().getId(),
                appointment.getTechnician().getId(),
                appointment.getServiceBay().getId(),
                appointment.getStartTime(),
                appointment.getEndTime(),
                appointment.getStatus());
    }
}
