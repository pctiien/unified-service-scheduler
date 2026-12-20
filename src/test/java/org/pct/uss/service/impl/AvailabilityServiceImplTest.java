package org.pct.uss.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.pct.uss.domain.AppointmentStatus;
import org.pct.uss.domain.model.ServiceBay;
import org.pct.uss.domain.model.ServiceType;
import org.pct.uss.domain.model.Technician;
import org.pct.uss.exception.ResourceNotFoundException;
import org.pct.uss.metrics.AppointmentMetrics;
import org.pct.uss.repository.DealershipRepository;
import org.pct.uss.repository.ServiceBayRepository;
import org.pct.uss.repository.ServiceTypeRepository;
import org.pct.uss.repository.TechnicianRepository;
import org.pct.uss.service.dto.AvailabilityResult;
import org.springframework.data.domain.Pageable;

@ExtendWith(MockitoExtension.class)
class AvailabilityServiceImplTest {

    private static final Long DEALERSHIP_ID = 1L;
    private static final Long SERVICE_TYPE_ID = 2L;
    private static final OffsetDateTime REQUESTED_START =
            OffsetDateTime.parse("2026-12-21T10:20:00+07:00");
    private static final LocalDateTime START_UTC = LocalDateTime.of(2026, 12, 21, 3, 20);
    private static final LocalDateTime END_UTC = LocalDateTime.of(2026, 12, 21, 4, 50);

    @Mock
    private DealershipRepository dealershipRepository;

    @Mock
    private ServiceTypeRepository serviceTypeRepository;

    @Mock
    private TechnicianRepository technicianRepository;

    @Mock
    private ServiceBayRepository serviceBayRepository;

    @Mock
    private AppointmentMetrics appointmentMetrics;

    @InjectMocks
    private AvailabilityServiceImpl service;

    @Test
    void givenMissingServiceType_whenCheckAvailability_thenNotFound() {
        // given
        when(serviceTypeRepository.findById(SERVICE_TYPE_ID)).thenReturn(Optional.empty());

        // when
        Throwable thrown = catchThrowable(
                () -> service.check(DEALERSHIP_ID, SERVICE_TYPE_ID, REQUESTED_START));

        // then
        assertThat(thrown)
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Service type not found: 2");
        verifyNoInteractions(dealershipRepository, technicianRepository, serviceBayRepository,
                appointmentMetrics);
    }

    @Test
    void givenMissingDealership_whenCheckAvailability_thenNotFound() {
        // given
        when(serviceTypeRepository.findById(SERVICE_TYPE_ID)).thenReturn(Optional.of(serviceType()));
        when(dealershipRepository.existsById(DEALERSHIP_ID)).thenReturn(false);

        // when
        Throwable thrown = catchThrowable(
                () -> service.check(DEALERSHIP_ID, SERVICE_TYPE_ID, REQUESTED_START));

        // then
        assertThat(thrown)
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Dealership not found: 1");
        verifyNoInteractions(technicianRepository, serviceBayRepository, appointmentMetrics);
    }

    @Test
    void givenNoTechnicians_whenCheckAvailability_thenUnavailable() {
        // given
        stubLookups();
        stubCandidateQueries(List.of(), List.of(20L));
        when(serviceBayRepository.findAllById(List.of(20L)))
                .thenReturn(List.of(serviceBay(20L, "Bay 20")));

        // when
        AvailabilityResult result = service.check(
                DEALERSHIP_ID, SERVICE_TYPE_ID, REQUESTED_START);

        // then
        assertThat(result.available()).isFalse();
        assertThat(result.availableTechnicians()).isEmpty();
        assertThat(result.availableServiceBays())
                .containsExactly(new AvailabilityResult.ServiceBaySummary(20L, "Bay 20"));
    }

    @Test
    void givenNoServiceBays_whenCheckAvailability_thenUnavailable() {
        // given
        stubLookups();
        stubCandidateQueries(List.of(10L), List.of());
        when(technicianRepository.findAllById(List.of(10L)))
                .thenReturn(List.of(technician(10L, "Tech 10")));

        // when
        AvailabilityResult result = service.check(
                DEALERSHIP_ID, SERVICE_TYPE_ID, REQUESTED_START);

        // then
        assertThat(result.available()).isFalse();
        assertThat(result.availableTechnicians())
                .containsExactly(new AvailabilityResult.TechnicianSummary(10L, "Tech 10"));
        assertThat(result.availableServiceBays()).isEmpty();
    }

    @Test
    void givenNoResources_whenCheckAvailability_thenUnavailable() {
        // given
        stubLookups();
        stubCandidateQueries(List.of(), List.of());

        // when
        AvailabilityResult result = service.check(
                DEALERSHIP_ID, SERVICE_TYPE_ID, REQUESTED_START);

        // then
        assertThat(result.available()).isFalse();
        assertThat(result.requiredDurationMinutes()).isEqualTo(90);
        assertThat(result.availableTechnicians()).isEmpty();
        assertThat(result.availableServiceBays()).isEmpty();
        verify(appointmentMetrics).recordAvailability(eq(false), anyLong());
    }

    @Test
    void givenUnsortedCandidates_whenCheckAvailability_thenReturnsSortedUtcUnpagedResult() {
        // given
        stubLookups();
        stubCandidateQueries(List.of(11L, 10L), List.of(21L, 20L));
        when(technicianRepository.findAllById(List.of(11L, 10L))).thenReturn(List.of(
                technician(11L, "Tech 11"),
                technician(10L, "Tech 10")));
        when(serviceBayRepository.findAllById(List.of(21L, 20L))).thenReturn(List.of(
                serviceBay(21L, "Bay 21"),
                serviceBay(20L, "Bay 20")));

        // when
        AvailabilityResult result = service.check(
                DEALERSHIP_ID, SERVICE_TYPE_ID, REQUESTED_START);

        // then
        assertThat(result.available()).isTrue();
        assertThat(result.requiredDurationMinutes()).isEqualTo(90);
        assertThat(result.availableTechnicians()).containsExactly(
                new AvailabilityResult.TechnicianSummary(10L, "Tech 10"),
                new AvailabilityResult.TechnicianSummary(11L, "Tech 11"));
        assertThat(result.availableServiceBays()).containsExactly(
                new AvailabilityResult.ServiceBaySummary(20L, "Bay 20"),
                new AvailabilityResult.ServiceBaySummary(21L, "Bay 21"));

        verify(technicianRepository).findAvailableQualifiedTechnicianIds(
                DEALERSHIP_ID, SERVICE_TYPE_ID, AppointmentStatus.CONFIRMED,
                START_UTC, END_UTC, Pageable.unpaged());
        verify(serviceBayRepository).findAvailableServiceBayIds(
                DEALERSHIP_ID, AppointmentStatus.CONFIRMED,
                START_UTC, END_UTC, Pageable.unpaged());
        verify(appointmentMetrics).recordAvailability(eq(true), anyLong());
    }

    private void stubLookups() {
        when(serviceTypeRepository.findById(SERVICE_TYPE_ID)).thenReturn(Optional.of(serviceType()));
        when(dealershipRepository.existsById(DEALERSHIP_ID)).thenReturn(true);
    }

    private void stubCandidateQueries(List<Long> technicianIds, List<Long> bayIds) {
        when(technicianRepository.findAvailableQualifiedTechnicianIds(
                DEALERSHIP_ID, SERVICE_TYPE_ID, AppointmentStatus.CONFIRMED,
                START_UTC, END_UTC, Pageable.unpaged()))
                .thenReturn(technicianIds);
        when(serviceBayRepository.findAvailableServiceBayIds(
                DEALERSHIP_ID, AppointmentStatus.CONFIRMED,
                START_UTC, END_UTC, Pageable.unpaged()))
                .thenReturn(bayIds);
    }

    private ServiceType serviceType() {
        ServiceType serviceType = new ServiceType();
        serviceType.setId(SERVICE_TYPE_ID);
        serviceType.setDurationMinutes(90);
        return serviceType;
    }

    private Technician technician(Long id, String fullName) {
        Technician technician = new Technician();
        technician.setId(id);
        technician.setFullName(fullName);
        return technician;
    }

    private ServiceBay serviceBay(Long id, String name) {
        ServiceBay serviceBay = new ServiceBay();
        serviceBay.setId(id);
        serviceBay.setName(name);
        return serviceBay;
    }
}
