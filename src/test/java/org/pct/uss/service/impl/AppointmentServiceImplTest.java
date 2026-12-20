package org.pct.uss.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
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
import org.pct.uss.domain.model.Appointment;
import org.pct.uss.domain.model.Customer;
import org.pct.uss.domain.model.Dealership;
import org.pct.uss.domain.model.ServiceBay;
import org.pct.uss.domain.model.ServiceType;
import org.pct.uss.domain.model.Technician;
import org.pct.uss.domain.model.Vehicle;
import org.pct.uss.exception.AppointmentConflictException;
import org.pct.uss.exception.RequestValidationException;
import org.pct.uss.exception.ResourceNotFoundException;
import org.pct.uss.repository.AppointmentRepository;
import org.pct.uss.service.dto.BookingResult;

@ExtendWith(MockitoExtension.class)
class AppointmentServiceImplTest {

    private static final Long APPOINTMENT_ID = 99L;
    private static final Long DEALERSHIP_ID = 1L;
    private static final OffsetDateTime REQUESTED_FROM =
            OffsetDateTime.parse("2026-12-21T10:00:00+07:00");
    private static final OffsetDateTime REQUESTED_TO =
            OffsetDateTime.parse("2026-12-21T12:00:00+07:00");
    private static final LocalDateTime WINDOW_START_UTC = LocalDateTime.of(2026, 12, 21, 3, 0);
    private static final LocalDateTime WINDOW_END_UTC = LocalDateTime.of(2026, 12, 21, 5, 0);
    private static final LocalDateTime START_UTC = LocalDateTime.of(2026, 12, 21, 3, 30);

    @Mock
    private AppointmentRepository appointmentRepository;

    @InjectMocks
    private AppointmentServiceImpl service;

    @Test
    void givenStoredAppointment_whenGet_thenMapsToBookingResult() {
        // given
        Appointment appointment = appointment(AppointmentStatus.CONFIRMED, START_UTC);
        when(appointmentRepository.findById(APPOINTMENT_ID))
                .thenReturn(Optional.of(appointment));

        // when
        BookingResult result = service.get(APPOINTMENT_ID);

        // then
        assertThat(result).isEqualTo(BookingResult.from(appointment));
        verify(appointmentRepository).findById(APPOINTMENT_ID);
    }

    @Test
    void givenMissingAppointment_whenGet_thenNotFound() {
        // given
        when(appointmentRepository.findById(APPOINTMENT_ID)).thenReturn(Optional.empty());

        // when
        Throwable thrown = catchThrowable(() -> service.get(APPOINTMENT_ID));

        // then
        assertThat(thrown)
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Appointment not found: 99");
    }

    @Test
    void givenAppointmentsInWindow_whenList_thenQueriesUtcWindowAndMapsResults() {
        // given
        Appointment first = appointment(AppointmentStatus.CONFIRMED, START_UTC);
        Appointment second = appointment(AppointmentStatus.CANCELLED, START_UTC.plusHours(1));
        when(appointmentRepository.findOverlappingForDealershipWindow(
                DEALERSHIP_ID, WINDOW_START_UTC, WINDOW_END_UTC))
                .thenReturn(List.of(first, second));

        // when
        List<BookingResult> results = service.list(DEALERSHIP_ID, REQUESTED_FROM, REQUESTED_TO);

        // then
        assertThat(results).containsExactly(
                BookingResult.from(first),
                BookingResult.from(second));
        verify(appointmentRepository).findOverlappingForDealershipWindow(
                DEALERSHIP_ID, WINDOW_START_UTC, WINDOW_END_UTC);
    }

    @Test
    void givenInvalidWindow_whenList_thenThrowsValidationException() {
        // given
        OffsetDateTime laterFrom = OffsetDateTime.parse("2026-12-21T12:00:00+07:00");
        OffsetDateTime earlierTo = OffsetDateTime.parse("2026-12-21T10:00:00+07:00");

        // when
        Throwable thrown = catchThrowable(
                () -> service.list(DEALERSHIP_ID, laterFrom, earlierTo));

        // then
        assertThat(thrown)
                .isInstanceOf(RequestValidationException.class)
                .hasMessage("from must be before to");
        verifyNoInteractions(appointmentRepository);
    }

    @Test
    void givenConfirmedAppointment_whenCancel_thenMarksCancelled() {
        // given
        Appointment appointment = appointment(AppointmentStatus.CONFIRMED, START_UTC);
        when(appointmentRepository.findById(APPOINTMENT_ID))
                .thenReturn(Optional.of(appointment));

        // when
        service.cancel(APPOINTMENT_ID);

        // then
        assertThat(appointment.getStatus()).isEqualTo(AppointmentStatus.CANCELLED);
    }

    @Test
    void givenAlreadyCancelledAppointment_whenCancel_thenLeavesCancelled() {
        // given
        Appointment appointment = appointment(AppointmentStatus.CANCELLED, START_UTC);
        when(appointmentRepository.findById(APPOINTMENT_ID))
                .thenReturn(Optional.of(appointment));

        // when
        service.cancel(APPOINTMENT_ID);

        // then
        assertThat(appointment.getStatus()).isEqualTo(AppointmentStatus.CANCELLED);
    }

    @Test
    void givenCompletedAppointment_whenCancel_thenConflict() {
        // given
        Appointment appointment = appointment(AppointmentStatus.COMPLETED, START_UTC);
        when(appointmentRepository.findById(APPOINTMENT_ID))
                .thenReturn(Optional.of(appointment));

        // when
        Throwable thrown = catchThrowable(() -> service.cancel(APPOINTMENT_ID));

        // then
        assertThat(thrown)
                .isInstanceOf(AppointmentConflictException.class)
                .hasMessage("Completed appointment cannot be cancelled");
        assertThat(appointment.getStatus()).isEqualTo(AppointmentStatus.COMPLETED);
    }

    @Test
    void givenMissingAppointment_whenCancel_thenNotFound() {
        // given
        when(appointmentRepository.findById(APPOINTMENT_ID)).thenReturn(Optional.empty());

        // when
        Throwable thrown = catchThrowable(() -> service.cancel(APPOINTMENT_ID));

        // then
        assertThat(thrown)
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Appointment not found: 99");
    }

    private Appointment appointment(AppointmentStatus status, LocalDateTime start) {
        Customer customer = new Customer();
        customer.setId(5L);
        Vehicle vehicle = new Vehicle();
        vehicle.setId(1L);
        vehicle.setCustomer(customer);
        Dealership dealership = new Dealership();
        dealership.setId(DEALERSHIP_ID);
        ServiceType serviceType = new ServiceType();
        serviceType.setId(2L);
        Technician technician = new Technician();
        technician.setId(10L);
        ServiceBay serviceBay = new ServiceBay();
        serviceBay.setId(20L);

        Appointment appointment = new Appointment();
        appointment.setId(APPOINTMENT_ID);
        appointment.setCustomer(customer);
        appointment.setVehicle(vehicle);
        appointment.setDealership(dealership);
        appointment.setServiceType(serviceType);
        appointment.setTechnician(technician);
        appointment.setServiceBay(serviceBay);
        appointment.setStartTime(start);
        appointment.setEndTime(start.plusMinutes(90));
        appointment.setStatus(status);
        return appointment;
    }
}
