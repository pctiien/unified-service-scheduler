package org.pct.uss.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.pct.uss.domain.AppointmentStatus;
import org.pct.uss.domain.model.Appointment;
import org.pct.uss.domain.model.Customer;
import org.pct.uss.domain.model.Dealership;
import org.pct.uss.domain.model.ServiceBay;
import org.pct.uss.domain.model.ServiceType;
import org.pct.uss.domain.model.Technician;
import org.pct.uss.domain.model.Vehicle;
import org.pct.uss.exception.AppointmentConflictException;
import org.pct.uss.exception.ResourceNotFoundException;
import org.pct.uss.repository.AppointmentRepository;
import org.pct.uss.repository.DealershipRepository;
import org.pct.uss.repository.ServiceBayRepository;
import org.pct.uss.repository.ServiceTypeRepository;
import org.pct.uss.repository.TechnicianRepository;
import org.pct.uss.repository.VehicleRepository;
import org.pct.uss.service.dto.BookingCommand;
import org.pct.uss.service.dto.BookingResult;
import org.springframework.data.domain.PageRequest;

@ExtendWith(MockitoExtension.class)
class BookingCoreServiceImplTest {

    private static final Long VEHICLE_ID = 1L;
    private static final Long SERVICE_TYPE_ID = 2L;
    private static final Long DEALERSHIP_ID = 1L;
    private static final Long CUSTOMER_ID = 5L;
    private static final Long TECHNICIAN_ID = 10L;
    private static final Long SERVICE_BAY_ID = 20L;
    private static final OffsetDateTime REQUESTED_START =
            OffsetDateTime.parse("2026-12-21T10:20:00+07:00");
    private static final LocalDateTime START_UTC = LocalDateTime.of(2026, 12, 21, 3, 20);
    private static final LocalDateTime END_UTC = LocalDateTime.of(2026, 12, 21, 4, 50);
    private static final PageRequest BOOKING_CANDIDATE_PAGE = PageRequest.of(0, 1);

    @Mock
    private VehicleRepository vehicleRepository;

    @Mock
    private ServiceTypeRepository serviceTypeRepository;

    @Mock
    private DealershipRepository dealershipRepository;

    @Mock
    private TechnicianRepository technicianRepository;

    @Mock
    private ServiceBayRepository serviceBayRepository;

    @Mock
    private AppointmentRepository appointmentRepository;

    @InjectMocks
    private BookingCoreServiceImpl service;

    @Test
    void givenValidBooking_whenBook_thenPersistsConfirmedAppointment() {
        // given
        stubLookups();
        stubCandidateQueries(List.of(TECHNICIAN_ID), List.of(SERVICE_BAY_ID));
        stubSuccessfulLocksAndRechecks(TECHNICIAN_ID, SERVICE_BAY_ID);
        when(appointmentRepository.save(any(Appointment.class))).thenAnswer(invocation -> {
            Appointment appointment = invocation.getArgument(0);
            appointment.setId(99L);
            return appointment;
        });

        // when
        BookingResult result = service.book(bookingCommand());

        // then
        assertThat(result).isEqualTo(new BookingResult(
                99L, CUSTOMER_ID, VEHICLE_ID, DEALERSHIP_ID, SERVICE_TYPE_ID,
                TECHNICIAN_ID, SERVICE_BAY_ID, START_UTC, END_UTC, AppointmentStatus.CONFIRMED));

        ArgumentCaptor<Appointment> savedAppointment = ArgumentCaptor.forClass(Appointment.class);
        verify(appointmentRepository).save(savedAppointment.capture());
        Appointment appointment = savedAppointment.getValue();
        assertThat(appointment.getCustomer().getId()).isEqualTo(CUSTOMER_ID);
        assertThat(appointment.getVehicle().getId()).isEqualTo(VEHICLE_ID);
        assertThat(appointment.getDealership().getId()).isEqualTo(DEALERSHIP_ID);
        assertThat(appointment.getServiceType().getId()).isEqualTo(SERVICE_TYPE_ID);
        assertThat(appointment.getTechnician().getId()).isEqualTo(TECHNICIAN_ID);
        assertThat(appointment.getServiceBay().getId()).isEqualTo(SERVICE_BAY_ID);
        assertThat(appointment.getStartTime()).isEqualTo(START_UTC);
        assertThat(appointment.getEndTime()).isEqualTo(END_UTC);
        assertThat(appointment.getStatus()).isEqualTo(AppointmentStatus.CONFIRMED);

        verify(technicianRepository).findAvailableQualifiedTechnicianIds(
                DEALERSHIP_ID, SERVICE_TYPE_ID, AppointmentStatus.CONFIRMED,
                START_UTC, END_UTC, BOOKING_CANDIDATE_PAGE);
        verify(serviceBayRepository).findAvailableServiceBayIds(
                DEALERSHIP_ID, AppointmentStatus.CONFIRMED,
                START_UTC, END_UTC, BOOKING_CANDIDATE_PAGE);

        InOrder lockOrder = inOrder(technicianRepository, serviceBayRepository);
        lockOrder.verify(technicianRepository).findForUpdate(TECHNICIAN_ID);
        lockOrder.verify(serviceBayRepository).findForUpdate(SERVICE_BAY_ID);
    }

    @Test
    void givenMissingServiceType_whenBook_thenNotFound() {
        // given
        when(serviceTypeRepository.findById(SERVICE_TYPE_ID)).thenReturn(Optional.empty());

        // when
        Throwable thrown = catchThrowable(() -> service.book(bookingCommand()));

        // then
        assertThat(thrown)
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Service type not found: 2");
        verifyNoInteractions(vehicleRepository, dealershipRepository, technicianRepository,
                serviceBayRepository, appointmentRepository);
    }

    @Test
    void givenMissingVehicle_whenBook_thenNotFound() {
        // given
        when(serviceTypeRepository.findById(SERVICE_TYPE_ID)).thenReturn(Optional.of(serviceType()));
        when(vehicleRepository.findById(VEHICLE_ID)).thenReturn(Optional.empty());

        // when
        Throwable thrown = catchThrowable(() -> service.book(bookingCommand()));

        // then
        assertThat(thrown)
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Vehicle not found: 1");
        verifyNoInteractions(dealershipRepository, technicianRepository,
                serviceBayRepository, appointmentRepository);
    }

    @Test
    void givenMissingDealership_whenBook_thenNotFound() {
        // given
        when(serviceTypeRepository.findById(SERVICE_TYPE_ID)).thenReturn(Optional.of(serviceType()));
        when(vehicleRepository.findById(VEHICLE_ID)).thenReturn(Optional.of(vehicle()));
        when(dealershipRepository.findById(DEALERSHIP_ID)).thenReturn(Optional.empty());

        // when
        Throwable thrown = catchThrowable(() -> service.book(bookingCommand()));

        // then
        assertThat(thrown)
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Dealership not found: 1");
        verifyNoInteractions(technicianRepository, serviceBayRepository, appointmentRepository);
    }

    @Test
    void givenNoQualifiedTechnician_whenBook_thenConflict() {
        // given
        stubLookups();
        stubCandidateQueries(List.of(), List.of(SERVICE_BAY_ID));

        // when
        Throwable thrown = catchThrowable(() -> service.book(bookingCommand()));

        // then
        assertThat(thrown)
                .isInstanceOf(AppointmentConflictException.class)
                .hasMessage("No qualified technician or service bay is available for the requested interval");
        verify(technicianRepository, never()).findForUpdate(anyLong());
        verify(serviceBayRepository, never()).findForUpdate(anyLong());
        verifyNoInteractions(appointmentRepository);
    }

    @Test
    void givenNoServiceBay_whenBook_thenConflict() {
        // given
        stubLookups();
        stubCandidateQueries(List.of(TECHNICIAN_ID), List.of());

        // when
        Throwable thrown = catchThrowable(() -> service.book(bookingCommand()));

        // then
        assertThat(thrown)
                .isInstanceOf(AppointmentConflictException.class)
                .hasMessage("No qualified technician or service bay is available for the requested interval");
        verify(technicianRepository, never()).findForUpdate(anyLong());
        verify(serviceBayRepository, never()).findForUpdate(anyLong());
        verifyNoInteractions(appointmentRepository);
    }

    @Test
    void givenNoResources_whenBook_thenConflict() {
        // given
        stubLookups();
        stubCandidateQueries(List.of(), List.of());

        // when
        Throwable thrown = catchThrowable(() -> service.book(bookingCommand()));

        // then
        assertThat(thrown)
                .isInstanceOf(AppointmentConflictException.class)
                .hasMessage("No qualified technician or service bay is available for the requested interval");
        verify(technicianRepository, never()).findForUpdate(anyLong());
        verify(serviceBayRepository, never()).findForUpdate(anyLong());
        verifyNoInteractions(appointmentRepository);
    }

    @Test
    void givenSelectedTechnicianDisappears_whenBook_thenConflict() {
        // given
        stubLookups();
        stubCandidateQueries(List.of(TECHNICIAN_ID), List.of(SERVICE_BAY_ID));
        when(technicianRepository.findForUpdate(TECHNICIAN_ID)).thenReturn(Optional.empty());

        // when
        Throwable thrown = catchThrowable(() -> service.book(bookingCommand()));

        // then
        assertThat(thrown)
                .isInstanceOf(AppointmentConflictException.class)
                .hasMessage("Selected technician is no longer available");
        verify(serviceBayRepository, never()).findForUpdate(anyLong());
        verifyNoInteractions(appointmentRepository);
    }

    @Test
    void givenSelectedServiceBayDisappears_whenBook_thenConflict() {
        // given
        stubLookups();
        stubCandidateQueries(List.of(TECHNICIAN_ID), List.of(SERVICE_BAY_ID));
        when(technicianRepository.findForUpdate(TECHNICIAN_ID))
                .thenReturn(Optional.of(technician()));
        when(serviceBayRepository.findForUpdate(SERVICE_BAY_ID)).thenReturn(Optional.empty());

        // when
        Throwable thrown = catchThrowable(() -> service.book(bookingCommand()));

        // then
        assertThat(thrown)
                .isInstanceOf(AppointmentConflictException.class)
                .hasMessage("Selected service bay is no longer available");
        verifyNoInteractions(appointmentRepository);
    }

    @Test
    void givenTechnicianOverlapAtRecheck_whenBook_thenConflict() {
        // given
        stubLookups();
        stubCandidateQueries(List.of(TECHNICIAN_ID), List.of(SERVICE_BAY_ID));
        stubLocks(TECHNICIAN_ID, SERVICE_BAY_ID);
        when(appointmentRepository.findOverlappingForTechnicianForUpdate(
                TECHNICIAN_ID, AppointmentStatus.CONFIRMED, START_UTC, END_UTC))
                .thenReturn(List.of(new Appointment()));
        when(appointmentRepository.findOverlappingForServiceBayForUpdate(
                SERVICE_BAY_ID, AppointmentStatus.CONFIRMED, START_UTC, END_UTC))
                .thenReturn(List.of());

        // when
        Throwable thrown = catchThrowable(() -> service.book(bookingCommand()));

        // then
        assertThat(thrown)
                .isInstanceOf(AppointmentConflictException.class)
                .hasMessage("Technician or service bay is no longer available for the requested interval");
        verify(appointmentRepository, never()).save(any());
    }

    @Test
    void givenServiceBayOverlapAtRecheck_whenBook_thenConflict() {
        // given
        stubLookups();
        stubCandidateQueries(List.of(TECHNICIAN_ID), List.of(SERVICE_BAY_ID));
        stubLocks(TECHNICIAN_ID, SERVICE_BAY_ID);
        when(appointmentRepository.findOverlappingForTechnicianForUpdate(
                TECHNICIAN_ID, AppointmentStatus.CONFIRMED, START_UTC, END_UTC))
                .thenReturn(List.of());
        when(appointmentRepository.findOverlappingForServiceBayForUpdate(
                SERVICE_BAY_ID, AppointmentStatus.CONFIRMED, START_UTC, END_UTC))
                .thenReturn(List.of(new Appointment()));

        // when
        Throwable thrown = catchThrowable(() -> service.book(bookingCommand()));

        // then
        assertThat(thrown)
                .isInstanceOf(AppointmentConflictException.class)
                .hasMessage("Technician or service bay is no longer available for the requested interval");
        verify(appointmentRepository, never()).save(any());
    }

    @Test
    void givenBothOverlapsAtRecheck_whenBook_thenConflict() {
        // given
        stubLookups();
        stubCandidateQueries(List.of(TECHNICIAN_ID), List.of(SERVICE_BAY_ID));
        stubLocks(TECHNICIAN_ID, SERVICE_BAY_ID);
        when(appointmentRepository.findOverlappingForTechnicianForUpdate(
                TECHNICIAN_ID, AppointmentStatus.CONFIRMED, START_UTC, END_UTC))
                .thenReturn(List.of(new Appointment()));
        when(appointmentRepository.findOverlappingForServiceBayForUpdate(
                SERVICE_BAY_ID, AppointmentStatus.CONFIRMED, START_UTC, END_UTC))
                .thenReturn(List.of(new Appointment()));

        // when
        Throwable thrown = catchThrowable(() -> service.book(bookingCommand()));

        // then
        assertThat(thrown)
                .isInstanceOf(AppointmentConflictException.class)
                .hasMessage("Technician or service bay is no longer available for the requested interval");
        verify(appointmentRepository, never()).save(any());
    }

    private BookingCommand bookingCommand() {
        return new BookingCommand(VEHICLE_ID, SERVICE_TYPE_ID, DEALERSHIP_ID, REQUESTED_START, null);
    }

    private void stubLookups() {
        when(serviceTypeRepository.findById(SERVICE_TYPE_ID)).thenReturn(Optional.of(serviceType()));
        when(vehicleRepository.findById(VEHICLE_ID)).thenReturn(Optional.of(vehicle()));
        when(dealershipRepository.findById(DEALERSHIP_ID)).thenReturn(Optional.of(dealership()));
    }

    private void stubCandidateQueries(List<Long> technicianIds, List<Long> bayIds) {
        when(technicianRepository.findAvailableQualifiedTechnicianIds(
                DEALERSHIP_ID, SERVICE_TYPE_ID, AppointmentStatus.CONFIRMED,
                START_UTC, END_UTC, BOOKING_CANDIDATE_PAGE))
                .thenReturn(technicianIds);
        when(serviceBayRepository.findAvailableServiceBayIds(
                DEALERSHIP_ID, AppointmentStatus.CONFIRMED,
                START_UTC, END_UTC, BOOKING_CANDIDATE_PAGE))
                .thenReturn(bayIds);
    }

    private void stubLocks(Long technicianId, Long bayId) {
        when(technicianRepository.findForUpdate(technicianId))
                .thenReturn(Optional.of(technician()));
        when(serviceBayRepository.findForUpdate(bayId))
                .thenReturn(Optional.of(serviceBay()));
    }

    private void stubSuccessfulLocksAndRechecks(Long technicianId, Long bayId) {
        stubLocks(technicianId, bayId);
        when(appointmentRepository.findOverlappingForTechnicianForUpdate(
                technicianId, AppointmentStatus.CONFIRMED, START_UTC, END_UTC))
                .thenReturn(List.of());
        when(appointmentRepository.findOverlappingForServiceBayForUpdate(
                bayId, AppointmentStatus.CONFIRMED, START_UTC, END_UTC))
                .thenReturn(List.of());
    }

    private ServiceType serviceType() {
        ServiceType serviceType = new ServiceType();
        serviceType.setId(SERVICE_TYPE_ID);
        serviceType.setDurationMinutes(90);
        return serviceType;
    }

    private Vehicle vehicle() {
        Customer customer = new Customer();
        customer.setId(CUSTOMER_ID);
        Vehicle vehicle = new Vehicle();
        vehicle.setId(VEHICLE_ID);
        vehicle.setCustomer(customer);
        return vehicle;
    }

    private Dealership dealership() {
        Dealership dealership = new Dealership();
        dealership.setId(DEALERSHIP_ID);
        return dealership;
    }

    private Technician technician() {
        Technician technician = new Technician();
        technician.setId(TECHNICIAN_ID);
        return technician;
    }

    private ServiceBay serviceBay() {
        ServiceBay serviceBay = new ServiceBay();
        serviceBay.setId(SERVICE_BAY_ID);
        return serviceBay;
    }
}
