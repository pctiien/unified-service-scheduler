package org.pct.uss.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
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
import org.pct.uss.domain.model.IdempotencyKey;
import org.pct.uss.domain.model.ServiceBay;
import org.pct.uss.domain.model.ServiceType;
import org.pct.uss.domain.model.Technician;
import org.pct.uss.domain.model.Vehicle;
import org.pct.uss.metrics.AppointmentMetrics;
import org.pct.uss.repository.IdempotencyKeyRepository;
import org.pct.uss.service.BookingCoreService;
import org.pct.uss.service.dto.BookingCommand;
import org.pct.uss.service.dto.BookingResult;
import org.pct.uss.service.dto.IdempotencyLookup;

@ExtendWith(MockitoExtension.class)
class BookingIdempotencyHandlerTest {

    private static final String KEY = "key-1";
    private static final String HASH = "hash-1";
    private static final BookingCommand COMMAND = new BookingCommand(
            1L, 2L, 1L, OffsetDateTime.parse("2026-12-21T10:20:00+07:00"), KEY);
    private static final BookingCommand NO_KEY_COMMAND = new BookingCommand(
            1L, 2L, 1L, OffsetDateTime.parse("2026-12-21T10:20:00+07:00"), null);
    private static final BookingResult RESULT = new BookingResult(
            99L, 5L, 1L, 1L, 2L, 10L, 20L,
            LocalDateTime.of(2026, 12, 21, 3, 20),
            LocalDateTime.of(2026, 12, 21, 4, 50),
            AppointmentStatus.CONFIRMED);

    @Mock
    private BookingCoreService bookingCoreService;

    @Mock
    private IdempotencyKeyRepository idempotencyKeyRepository;

    @Mock
    private AppointmentMetrics appointmentMetrics;

    @InjectMocks
    private BookingIdempotencyHandler handler;

    @Test
    void givenEquivalentInstantsAcrossOffsets_whenRequestHash_thenSameHash() {
        // given
        BookingCommand plusSeven = new BookingCommand(
                1L, 2L, 1L, OffsetDateTime.parse("2026-12-21T10:20:00+07:00"), KEY);
        BookingCommand utc = new BookingCommand(
                1L, 2L, 1L, OffsetDateTime.parse("2026-12-21T03:20:00Z"), KEY);

        // when
        String first = handler.requestHash(plusSeven);
        String second = handler.requestHash(utc);

        // then
        assertThat(first).isEqualTo(second).hasSize(64).matches("[0-9a-f]{64}");
    }

    @Test
    void givenChangedBookingPayload_whenRequestHash_thenDifferentHash() {
        // given
        BookingCommand original = new BookingCommand(
                1L, 2L, 1L, OffsetDateTime.parse("2026-12-21T10:20:00+07:00"), KEY);
        BookingCommand differentVehicle = new BookingCommand(
                2L, 2L, 1L, OffsetDateTime.parse("2026-12-21T10:20:00+07:00"), KEY);
        BookingCommand differentStart = new BookingCommand(
                1L, 2L, 1L, OffsetDateTime.parse("2026-12-21T11:20:00+07:00"), KEY);

        // when
        String originalHash = handler.requestHash(original);
        String differentVehicleHash = handler.requestHash(differentVehicle);
        String differentStartHash = handler.requestHash(differentStart);

        // then
        assertThat(differentVehicleHash).isNotEqualTo(originalHash);
        assertThat(differentStartHash).isNotEqualTo(originalHash);
    }

    @Test
    void givenDifferentIdempotencyKeys_whenRequestHash_thenSameHash() {
        // given
        BookingCommand first = new BookingCommand(
                1L, 2L, 1L, OffsetDateTime.parse("2026-12-21T10:20:00+07:00"), "key-1");
        BookingCommand second = new BookingCommand(
                1L, 2L, 1L, OffsetDateTime.parse("2026-12-21T10:20:00+07:00"), "key-2");

        // when
        String firstHash = handler.requestHash(first);
        String secondHash = handler.requestHash(second);

        // then
        assertThat(firstHash).isEqualTo(secondHash);
    }

    @Test
    void givenMissingStoredKey_whenFind_thenReturnsEmpty() {
        // given
        when(idempotencyKeyRepository.findById(KEY)).thenReturn(Optional.empty());

        // when
        Optional<IdempotencyLookup<BookingResult>> lookup = handler.find(COMMAND);

        // then
        assertThat(lookup).isEmpty();
    }

    @Test
    void givenStoredKeyAndAppointment_whenFind_thenMapsLookup() {
        // given
        Appointment appointment = appointment();
        IdempotencyKey stored = new IdempotencyKey();
        stored.setIdempotencyKey(KEY);
        stored.setRequestHash(HASH);
        stored.setAppointment(appointment);
        when(idempotencyKeyRepository.findById(KEY)).thenReturn(Optional.of(stored));

        // when
        Optional<IdempotencyLookup<BookingResult>> lookup = handler.find(COMMAND);

        // then
        assertThat(lookup).isPresent();
        assertThat(lookup.get().requestHash()).isEqualTo(HASH);
        assertThat(lookup.get().result()).isEqualTo(BookingResult.from(appointment));
    }

    @Test
    void givenBookingCommand_whenReserve_thenCallsNativeInsert() {
        // given
        BookingCommand command = COMMAND;

        // when
        handler.reserve(command, HASH);

        // then
        verify(idempotencyKeyRepository).insertReservation(KEY, HASH);
    }

    @Test
    void givenBookingResult_whenAttach_thenUpdatesReservationWithAppointmentId() {
        // given
        BookingCommand command = COMMAND;
        BookingResult result = RESULT;

        // when
        handler.attach(command, result);

        // then
        verify(idempotencyKeyRepository).attachAppointment(KEY, RESULT.id());
    }

    @Test
    void givenNullIdempotencyKey_whenPerform_thenDelegatesToBookingCore() {
        // given
        when(bookingCoreService.book(NO_KEY_COMMAND)).thenReturn(RESULT);

        // when
        BookingResult result = handler.perform(NO_KEY_COMMAND);

        // then
        assertThat(result).isSameAs(RESULT);
        verify(bookingCoreService).book(NO_KEY_COMMAND);
    }

    @Test
    void givenReplay_whenOnReplay_thenRecordsReplay() {
        // given
        BookingCommand command = COMMAND;

        // when
        handler.onReplay(command);

        // then
        verify(appointmentMetrics).recordIdempotentReplay();
    }

    @Test
    void givenBookingCommand_whenPerform_thenDelegatesToBookingCore() {
        // given
        when(bookingCoreService.book(COMMAND)).thenReturn(RESULT);

        // when
        BookingResult result = handler.perform(COMMAND);

        // then
        assertThat(result).isSameAs(RESULT);
        verify(bookingCoreService).book(COMMAND);
    }

    private Appointment appointment() {
        Customer customer = new Customer();
        customer.setId(5L);
        Vehicle vehicle = new Vehicle();
        vehicle.setId(1L);
        vehicle.setCustomer(customer);
        Dealership dealership = new Dealership();
        dealership.setId(1L);
        ServiceType serviceType = new ServiceType();
        serviceType.setId(2L);
        Technician technician = new Technician();
        technician.setId(10L);
        ServiceBay serviceBay = new ServiceBay();
        serviceBay.setId(20L);

        Appointment appointment = new Appointment();
        appointment.setId(99L);
        appointment.setCustomer(customer);
        appointment.setVehicle(vehicle);
        appointment.setDealership(dealership);
        appointment.setServiceType(serviceType);
        appointment.setTechnician(technician);
        appointment.setServiceBay(serviceBay);
        appointment.setStartTime(LocalDateTime.of(2026, 12, 21, 3, 20));
        appointment.setEndTime(LocalDateTime.of(2026, 12, 21, 4, 50));
        appointment.setStatus(AppointmentStatus.CONFIRMED);
        return appointment;
    }
}
