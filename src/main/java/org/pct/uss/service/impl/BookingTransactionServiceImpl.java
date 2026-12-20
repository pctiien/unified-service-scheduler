package org.pct.uss.service.impl;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.pct.uss.domain.AppointmentStatus;
import org.pct.uss.domain.model.Appointment;
import org.pct.uss.domain.model.Dealership;
import org.pct.uss.domain.model.ServiceBay;
import org.pct.uss.domain.model.ServiceType;
import org.pct.uss.domain.model.Technician;
import org.pct.uss.domain.model.Vehicle;
import org.pct.uss.domain.rule.TimeInterval;
import org.pct.uss.exception.AppointmentConflictException;
import org.pct.uss.exception.ResourceNotFoundException;
import org.pct.uss.repository.AppointmentRepository;
import org.pct.uss.repository.DealershipRepository;
import org.pct.uss.repository.ServiceBayRepository;
import org.pct.uss.repository.ServiceTypeRepository;
import org.pct.uss.repository.TechnicianRepository;
import org.pct.uss.repository.VehicleRepository;
import org.pct.uss.service.BookingTransactionService;
import org.pct.uss.service.IdempotencyService;
import org.pct.uss.service.dto.BookingCommand;
import org.pct.uss.service.dto.BookingResult;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class BookingTransactionServiceImpl implements BookingTransactionService {

    private final VehicleRepository vehicleRepository;
    private final ServiceTypeRepository serviceTypeRepository;
    private final DealershipRepository dealershipRepository;
    private final TechnicianRepository technicianRepository;
    private final ServiceBayRepository serviceBayRepository;
    private final AppointmentRepository appointmentRepository;
    private final IdempotencyService idempotencyService;

    @Override
    @Transactional
    public BookingResult book(BookingCommand request, String idempotencyKey, String requestHash) {
        ServiceType serviceType = serviceTypeRepository.findById(request.serviceTypeId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Service type not found: " + request.serviceTypeId()));
        Vehicle vehicle = vehicleRepository.findById(request.vehicleId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Vehicle not found: " + request.vehicleId()));
        Dealership dealership = dealershipRepository.findById(request.dealershipId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Dealership not found: " + request.dealershipId()));

        LocalDateTime start = request.startTime()
                .withOffsetSameInstant(ZoneOffset.UTC)
                .toLocalDateTime();
        TimeInterval interval = TimeInterval.of(start, serviceType.getDurationMinutes());

        // Reserve the idempotency key inside this transaction before taking resource locks.
        // A concurrent request with the same key blocks on the primary key and then gets a
        // duplicate-key failure, which the non-transactional orchestrator turns into a replay.
        // If this booking fails later, the reservation rolls back with the appointment.
        if (idempotencyKey != null) {
            idempotencyService.reserve(idempotencyKey, requestHash);
        }

        // Candidate selection is read-only and shared with AvailabilityService; booking
        // pages it to one candidate per resource. We deliberately lock only the chosen
        // technician/bay rows by PK and then re-check. A "SELECT ... FOR UPDATE" on the
        // availability join/NOT EXISTS query would widen the lock footprint to join/subquery
        // rows and duplicate the availability logic.
        List<Long> technicianIds = technicianRepository.findAvailableQualifiedTechnicianIds(
                dealership.getId(), serviceType.getId(), AppointmentStatus.CONFIRMED,
                interval.start(), interval.end(), PageRequest.of(0, 1));
        List<Long> bayIds = serviceBayRepository.findAvailableServiceBayIds(
                dealership.getId(), AppointmentStatus.CONFIRMED,
                interval.start(), interval.end(), PageRequest.of(0, 1));

        if (technicianIds.isEmpty() || bayIds.isEmpty()) {
            throw new AppointmentConflictException(
                    "No qualified technician or service bay is available for the requested interval");
        }

        Technician technician = technicianRepository.findForUpdate(technicianIds.getFirst())
                .orElseThrow(() -> new AppointmentConflictException(
                        "Selected technician is no longer available"));
        ServiceBay serviceBay = serviceBayRepository.findForUpdate(bayIds.getFirst())
                .orElseThrow(() -> new AppointmentConflictException(
                        "Selected service bay is no longer available"));

        boolean technicianBusy = !appointmentRepository
                .findOverlappingForTechnicianForUpdate(
                        technician.getId(), AppointmentStatus.CONFIRMED,
                        interval.start(), interval.end())
                .isEmpty();
        boolean bayBusy = !appointmentRepository
                .findOverlappingForServiceBayForUpdate(
                        serviceBay.getId(), AppointmentStatus.CONFIRMED,
                        interval.start(), interval.end())
                .isEmpty();

        if (technicianBusy || bayBusy) {
            throw new AppointmentConflictException(
                    "Technician or service bay is no longer available for the requested interval");
        }

        Appointment appointment = new Appointment();
        appointment.setCustomer(vehicle.getCustomer());
        appointment.setVehicle(vehicle);
        appointment.setDealership(dealership);
        appointment.setServiceType(serviceType);
        appointment.setTechnician(technician);
        appointment.setServiceBay(serviceBay);
        appointment.setStartTime(interval.start());
        appointment.setEndTime(interval.end());
        appointment.setStatus(AppointmentStatus.CONFIRMED);

        Appointment saved = appointmentRepository.save(appointment);

        if (idempotencyKey != null) {
            idempotencyService.attach(idempotencyKey, saved);
        }

        return BookingResult.from(saved);
    }
}
