package org.pct.uss.service.impl;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.pct.uss.service.AvailabilityService;
import org.pct.uss.service.dto.AvailabilityResult;
import org.pct.uss.exception.ResourceNotFoundException;
import org.pct.uss.metrics.AppointmentMetrics;
import org.pct.uss.domain.AppointmentStatus;
import org.pct.uss.domain.model.ServiceBay;
import org.pct.uss.domain.model.ServiceType;
import org.pct.uss.domain.model.Technician;
import org.pct.uss.domain.rule.TimeInterval;
import org.pct.uss.repository.DealershipRepository;
import org.pct.uss.repository.ServiceBayRepository;
import org.pct.uss.repository.ServiceTypeRepository;
import org.pct.uss.repository.TechnicianRepository;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class AvailabilityServiceImpl implements AvailabilityService {

    private final DealershipRepository dealershipRepository;
    private final ServiceTypeRepository serviceTypeRepository;
    private final TechnicianRepository technicianRepository;
    private final ServiceBayRepository serviceBayRepository;
    private final AppointmentMetrics appointmentMetrics;

    @Override
    @Transactional(readOnly = true)
    public AvailabilityResult check(Long dealershipId, Long serviceTypeId, OffsetDateTime requestedStart) {
        long startedAt = System.nanoTime();
        ServiceType serviceType = serviceTypeRepository.findById(serviceTypeId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Service type not found: " + serviceTypeId));

        if (!dealershipRepository.existsById(dealershipId)) {
            throw new ResourceNotFoundException("Dealership not found: " + dealershipId);
        }

        LocalDateTime start = requestedStart.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
        TimeInterval interval = TimeInterval.of(start, serviceType.getDurationMinutes());

        List<Long> technicianIds = technicianRepository.findAvailableQualifiedTechnicianIds(
                dealershipId, serviceTypeId, AppointmentStatus.CONFIRMED,
                interval.start(), interval.end(), Pageable.unpaged());
        List<Long> bayIds = serviceBayRepository.findAvailableServiceBayIds(
                dealershipId, AppointmentStatus.CONFIRMED,
                interval.start(), interval.end(), Pageable.unpaged());

        List<Technician> technicians = technicianRepository.findAllById(technicianIds).stream()
                .sorted(Comparator.comparing(Technician::getId))
                .toList();
        List<ServiceBay> bays = serviceBayRepository.findAllById(bayIds).stream()
                .sorted(Comparator.comparing(ServiceBay::getId))
                .toList();

        List<AvailabilityResult.TechnicianSummary> technicianSummaries = technicians.stream()
                .map(technician -> new AvailabilityResult.TechnicianSummary(
                        technician.getId(), technician.getFullName()))
                .toList();
        List<AvailabilityResult.ServiceBaySummary> baySummaries = bays.stream()
                .map(bay -> new AvailabilityResult.ServiceBaySummary(bay.getId(), bay.getName()))
                .toList();

        boolean available = !technicianSummaries.isEmpty() && !baySummaries.isEmpty();
        appointmentMetrics.recordAvailability(available, System.nanoTime() - startedAt);
        log.info("availability_checked dealershipId={} serviceTypeId={} available={}",
                dealershipId, serviceTypeId, available);

        return new AvailabilityResult(
                available,
                serviceType.getDurationMinutes(),
                technicianSummaries,
                baySummaries);
    }
}
