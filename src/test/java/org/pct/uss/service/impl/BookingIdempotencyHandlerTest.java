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
import org.pct.uss.repository.IdempotencyKeyRepository;
import org.pct.uss.service.BookingTransactionService;
import org.pct.uss.service.dto.BookingCommand;
import org.pct.uss.service.dto.BookingResult;
import org.pct.uss.service.dto.IdempotencyLookup;

@ExtendWith(MockitoExtension.class)
class BookingIdempotencyHandlerTest {

    private static final String KEY = "key-1";
    private static final String HASH = "hash-1";
    private static final BookingCommand COMMAND = new BookingCommand(
            1L, 2L, 1L, OffsetDateTime.parse("2026-12-21T10:20:00+07:00"));
    private static final BookingResult RESULT = new BookingResult(
            99L, 5L, 1L, 1L, 2L, 10L, 20L,
            LocalDateTime.of(2026, 12, 21, 3, 20),
            LocalDateTime.of(2026, 12, 21, 4, 50),
            AppointmentStatus.CONFIRMED);

    @Mock
    private BookingTransactionService bookingTransactionService;

    @Mock
    private IdempotencyKeyRepository idempotencyKeyRepository;

    @InjectMocks
    private BookingIdempotencyHandler handler;

    @Test
    void requestHashIsStableForEquivalentInstantsAcrossOffsets() {
        BookingCommand plusSeven = new BookingCommand(
                1L, 2L, 1L, OffsetDateTime.parse("2026-12-21T10:20:00+07:00"));
        BookingCommand utc = new BookingCommand(
                1L, 2L, 1L, OffsetDateTime.parse("2026-12-21T03:20:00Z"));

        String first = handler.requestHash(plusSeven);
        String second = handler.requestHash(utc);

        assertThat(first).isEqualTo(second).hasSize(64).matches("[0-9a-f]{64}");
    }

    @Test
    void requestHashChangesWhenBookingPayloadChanges() {
        BookingCommand original = new BookingCommand(
                1L, 2L, 1L, OffsetDateTime.parse("2026-12-21T10:20:00+07:00"));
        BookingCommand differentVehicle = new BookingCommand(
                2L, 2L, 1L, OffsetDateTime.parse("2026-12-21T10:20:00+07:00"));
        BookingCommand differentStart = new BookingCommand(
                1L, 2L, 1L, OffsetDateTime.parse("2026-12-21T11:20:00+07:00"));

        assertThat(handler.requestHash(differentVehicle))
                .isNotEqualTo(handler.requestHash(original));
        assertThat(handler.requestHash(differentStart))
                .isNotEqualTo(handler.requestHash(original));
    }

    @Test
    void findReturnsEmptyWhenKeyDoesNotExist() {
        when(idempotencyKeyRepository.findById(KEY)).thenReturn(Optional.empty());

        assertThat(handler.find(KEY)).isEmpty();
    }

    @Test
    void findMapsStoredKeyAndAppointment() {
        Appointment appointment = appointment();
        IdempotencyKey stored = new IdempotencyKey();
        stored.setIdempotencyKey(KEY);
        stored.setRequestHash(HASH);
        stored.setAppointment(appointment);
        when(idempotencyKeyRepository.findById(KEY)).thenReturn(Optional.of(stored));

        Optional<IdempotencyLookup<BookingResult>> lookup = handler.find(KEY);

        assertThat(lookup).isPresent();
        assertThat(lookup.get().requestHash()).isEqualTo(HASH);
        assertThat(lookup.get().result()).isEqualTo(BookingResult.from(appointment));
    }

    @Test
    void reserveCallsNativeInsert() {
        handler.reserve(KEY, HASH);

        verify(idempotencyKeyRepository).insertReservation(KEY, HASH);
    }

    @Test
    void attachCallsNativeUpdateWithResultId() {
        handler.attach(KEY, RESULT);

        verify(idempotencyKeyRepository).attachAppointment(KEY, RESULT.id());
    }

    @Test
    void performDelegatesToBookingTransactionService() {
        when(bookingTransactionService.book(COMMAND)).thenReturn(RESULT);

        BookingResult result = handler.perform(COMMAND);

        assertThat(result).isSameAs(RESULT);
        verify(bookingTransactionService).book(COMMAND);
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
