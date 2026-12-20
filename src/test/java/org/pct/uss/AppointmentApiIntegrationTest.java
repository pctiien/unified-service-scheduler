package org.pct.uss;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pct.uss.domain.AppointmentStatus;
import org.pct.uss.repository.AppointmentRepository;
import org.pct.uss.repository.IdempotencyKeyRepository;
import org.pct.uss.support.AbstractIntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
class AppointmentApiIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    AppointmentRepository appointmentRepository;

    @Autowired
    IdempotencyKeyRepository idempotencyKeyRepository;

    @BeforeEach
    void cleanBefore() {
        cleanDatabase();
    }

    @AfterEach
    void cleanAfter() {
        cleanDatabase();
    }

    @Test
    void getExistingAppointmentReturns200() throws Exception {
        mockMvc.perform(post("/api/v1/appointments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookingJson(1, 2, 1, "2026-12-21T10:20:00+07:00")))
                .andExpect(status().isCreated());

        Long id = jdbcTemplate.queryForObject("select id from appointments", Long.class);

        mockMvc.perform(get("/api/v1/appointments/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.customerId").value(1))
                .andExpect(jsonPath("$.vehicleId").value(1))
                .andExpect(jsonPath("$.dealershipId").value(1))
                .andExpect(jsonPath("$.serviceTypeId").value(2))
                .andExpect(jsonPath("$.technicianId").value(1))
                .andExpect(jsonPath("$.serviceBayId").value(1))
                .andExpect(jsonPath("$.startTime").value("2026-12-21T03:20:00Z"))
                .andExpect(jsonPath("$.endTime").value("2026-12-21T04:50:00Z"))
                .andExpect(jsonPath("$.status").value("CONFIRMED"));
    }

    @Test
    void getUnknownAppointmentReturns404() throws Exception {
        mockMvc.perform(get("/api/v1/appointments/{id}", 9999))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void listReturnsOverlappingAppointmentsForDealershipInStartOrder() throws Exception {
        insertAppointment(1L, 1L, 1L, 2L, 1L, 1L,
                LocalDateTime.of(2026, 12, 21, 3, 0), AppointmentStatus.CONFIRMED);
        insertAppointment(1L, 1L, 1L, 2L, 1L, 1L,
                LocalDateTime.of(2026, 12, 21, 5, 0), AppointmentStatus.CANCELLED);
        insertAppointment(2L, 2L, 2L, 2L, 3L, 3L,
                LocalDateTime.of(2026, 12, 21, 5, 0), AppointmentStatus.CONFIRMED);
        insertAppointment(1L, 1L, 1L, 2L, 1L, 1L,
                LocalDateTime.of(2026, 12, 21, 8, 0), AppointmentStatus.CONFIRMED);

        mockMvc.perform(get("/api/v1/appointments")
                        .param("dealershipId", "1")
                        .param("from", "2026-12-21T11:00:00+07:00")
                        .param("to", "2026-12-21T12:30:00+07:00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].dealershipId").value(1))
                .andExpect(jsonPath("$[0].startTime").value("2026-12-21T03:00:00Z"))
                .andExpect(jsonPath("$[0].status").value("CONFIRMED"))
                .andExpect(jsonPath("$[1].dealershipId").value(1))
                .andExpect(jsonPath("$[1].startTime").value("2026-12-21T05:00:00Z"))
                .andExpect(jsonPath("$[1].status").value("CANCELLED"));
    }

    @Test
    void listWithInvalidWindowReturns400() throws Exception {
        mockMvc.perform(get("/api/v1/appointments")
                        .param("dealershipId", "1")
                        .param("from", "2026-12-21T12:00:00+07:00")
                        .param("to", "2026-12-21T11:00:00+07:00"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.message").value("from must be before to"));
    }

    @Test
    void cancelConfirmedAppointmentFreesIntervalAndIsIdempotent() throws Exception {
        mockMvc.perform(post("/api/v1/appointments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookingJson(1, 2, 1, "2026-12-21T10:20:00+07:00")))
                .andExpect(status().isCreated());

        Long id = jdbcTemplate.queryForObject("select id from appointments", Long.class);

        mockMvc.perform(get("/api/v1/dealerships/1/availability")
                        .param("serviceTypeId", "2")
                        .param("startTime", "2026-12-21T10:20:00+07:00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(false));

        mockMvc.perform(delete("/api/v1/appointments/{id}", id))
                .andExpect(status().isNoContent());

        mockMvc.perform(delete("/api/v1/appointments/{id}", id))
                .andExpect(status().isNoContent());

        assertThat(appointmentRepository.findById(id).orElseThrow().getStatus())
                .isEqualTo(AppointmentStatus.CANCELLED);

        mockMvc.perform(get("/api/v1/dealerships/1/availability")
                        .param("serviceTypeId", "2")
                        .param("startTime", "2026-12-21T10:20:00+07:00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(true));

        mockMvc.perform(post("/api/v1/appointments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookingJson(1, 2, 1, "2026-12-21T10:20:00+07:00")))
                .andExpect(status().isCreated());
    }

    @Test
    void cancelUnknownAppointmentReturns404() throws Exception {
        mockMvc.perform(delete("/api/v1/appointments/{id}", 9999))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void cancelCompletedAppointmentReturns409() throws Exception {
        insertAppointment(1L, 1L, 1L, 2L, 1L, 1L,
                LocalDateTime.of(2026, 12, 21, 3, 0), AppointmentStatus.COMPLETED);
        Long id = jdbcTemplate.queryForObject("select id from appointments", Long.class);

        mockMvc.perform(delete("/api/v1/appointments/{id}", id))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("APPOINTMENT_CONFLICT"))
                .andExpect(jsonPath("$.message").value("Completed appointment cannot be cancelled"))
                .andExpect(jsonPath("$.traceId").value(matchesPattern("[0-9a-f]{32}")));
    }

    private void cleanDatabase() {
        idempotencyKeyRepository.deleteAllInBatch();
        appointmentRepository.deleteAllInBatch();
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

    private void insertAppointment(
            long customerId,
            long vehicleId,
            long dealershipId,
            long serviceTypeId,
            long technicianId,
            long serviceBayId,
            LocalDateTime start,
            AppointmentStatus status
    ) {
        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
        jdbcTemplate.update("""
                        INSERT INTO appointments
                            (customer_id, vehicle_id, dealership_id, service_type_id,
                             technician_id, service_bay_id, start_time, end_time, status)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                customerId, vehicleId, dealershipId, serviceTypeId,
                technicianId, serviceBayId,
                start.format(formatter), start.plusMinutes(90).format(formatter), status.name());
    }
}
