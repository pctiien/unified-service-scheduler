package org.pct.uss;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pct.uss.repository.AppointmentRepository;
import org.pct.uss.repository.IdempotencyKeyRepository;
import org.pct.uss.service.BookingService;
import org.pct.uss.service.dto.BookingCommand;
import org.pct.uss.service.dto.BookingResult;
import org.pct.uss.support.AbstractIntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@AutoConfigureMockMvc
class IdempotencyIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    AppointmentRepository appointmentRepository;

    @Autowired
    IdempotencyKeyRepository idempotencyKeyRepository;

    @Autowired
    BookingService bookingService;

    @Autowired
    PlatformTransactionManager transactionManager;

    @BeforeEach
    void cleanBefore() {
        cleanDatabase();
    }

    @AfterEach
    void cleanAfter() {
        cleanDatabase();
    }

    private void cleanDatabase() {
        idempotencyKeyRepository.deleteAllInBatch();
        appointmentRepository.deleteAllInBatch();
    }

    @Test
    void sameKeyAndPayloadReplaysExistingAppointment() throws Exception {
        mockMvc.perform(post("/api/v1/appointments")
                        .header("Idempotency-Key", "replay-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookingJson(1, 2, 1, "2026-12-21T10:20:00+07:00")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber());

        Long appointmentId = jdbcTemplate.queryForObject(
                "select id from appointments", Long.class);

        mockMvc.perform(post("/api/v1/appointments")
                        .header("Idempotency-Key", "replay-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookingJson(1, 2, 1, "2026-12-21T10:20:00+07:00")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(appointmentId))
                .andExpect(jsonPath("$.status").value("CONFIRMED"));

        assertThat(appointmentRepository.count()).isEqualTo(1);
        assertThat(idempotencyKeyRepository.count()).isEqualTo(1);
    }

    @Test
    void sameKeyWithDifferentPayloadReturnsConflict() throws Exception {
        mockMvc.perform(post("/api/v1/appointments")
                        .header("Idempotency-Key", "mismatch-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookingJson(1, 2, 1, "2026-12-21T10:20:00+07:00")))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/appointments")
                        .header("Idempotency-Key", "mismatch-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookingJson(1, 2, 1, "2026-12-21T11:00:00+07:00")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("APPOINTMENT_CONFLICT"));

        assertThat(appointmentRepository.count()).isEqualTo(1);
        assertThat(idempotencyKeyRepository.count()).isEqualTo(1);
    }

    @Test
    void invalidIdempotencyKeyReturnsValidationError() throws Exception {
        mockMvc.perform(post("/api/v1/appointments")
                        .header("Idempotency-Key", "   ")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookingJson(1, 2, 1, "2026-12-21T10:20:00+07:00")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.message").value("Idempotency-Key must not be blank"));

        assertThat(appointmentRepository.count()).isZero();
    }

    @Test
    void failedBookingDoesNotReserveKeyAndCanBeRetried() throws Exception {
        LocalDateTime busyStart = LocalDateTime.of(2026, 12, 21, 3, 0);
        insertAppointment(2, 1, busyStart);
        insertAppointment(3, 2, busyStart);

        mockMvc.perform(post("/api/v1/appointments")
                        .header("Idempotency-Key", "retry-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookingJson(1, 2, 1, "2026-12-21T10:00:00+07:00")))
                .andExpect(status().isConflict());

        assertThat(idempotencyKeyRepository.count()).isZero();

        appointmentRepository.deleteAllInBatch();

        mockMvc.perform(post("/api/v1/appointments")
                        .header("Idempotency-Key", "retry-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookingJson(1, 2, 1, "2026-12-21T10:00:00+07:00")))
                .andExpect(status().isCreated());

        assertThat(appointmentRepository.count()).isEqualTo(1);
        assertThat(idempotencyKeyRepository.count()).isEqualTo(1);
    }

    @Test
    void duplicateKeyReservationIsRejectedByUniqueConstraint() {
        bookingService.book(new BookingCommand(
                1L, 2L, 1L, OffsetDateTime.parse("2026-12-21T10:20:00+07:00")), "duplicate-key");

        TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);
        assertThatThrownBy(() -> transactionTemplate.execute(status -> {
            idempotencyKeyRepository.insertReservation("duplicate-key", "another-hash");
            return null;
        })).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void concurrentSameKeyCreatesOnlyOneAppointment() throws Exception {
        BookingCommand command = new BookingCommand(
                1L, 2L, 1L, OffsetDateTime.parse("2026-12-21T10:20:00+07:00"));
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<BookingResult> first = executor.submit(() -> {
                ready.countDown();
                assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                return bookingService.book(command, "concurrent-key");
            });
            Future<BookingResult> second = executor.submit(() -> {
                ready.countDown();
                assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                return bookingService.book(command, "concurrent-key");
            });

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            BookingResult firstResult = first.get(20, TimeUnit.SECONDS);
            BookingResult secondResult = second.get(20, TimeUnit.SECONDS);

            assertThat(firstResult.id()).isEqualTo(secondResult.id());
            assertThat(appointmentRepository.count()).isEqualTo(1);
            assertThat(idempotencyKeyRepository.count()).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }

    private String bookingJson(
            long vehicleId,
            long serviceTypeId,
            long dealershipId,
            String startTime
    ) {
        return """
                {"vehicleId":%d,"serviceTypeId":%d,"dealershipId":%d,"startTime":"%s"}
                """.formatted(vehicleId, serviceTypeId, dealershipId, startTime);
    }

    private void insertAppointment(long technicianId, long serviceBayId, LocalDateTime start) {
        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
        jdbcTemplate.update("""
                        INSERT INTO appointments
                            (customer_id, vehicle_id, dealership_id, service_type_id,
                             technician_id, service_bay_id, start_time, end_time, status)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'CONFIRMED')
                        """,
                1L, 1L, 1L, 2L,
                technicianId, serviceBayId,
                start.format(formatter), start.plusMinutes(90).format(formatter));
    }
}
