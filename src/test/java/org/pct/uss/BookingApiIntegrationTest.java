package org.pct.uss;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pct.uss.repository.AppointmentRepository;
import org.pct.uss.repository.IdempotencyKeyRepository;
import org.pct.uss.support.AbstractIntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
class BookingApiIntegrationTest extends AbstractIntegrationTest {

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

    private void cleanDatabase() {
        idempotencyKeyRepository.deleteAllInBatch();
        appointmentRepository.deleteAllInBatch();
    }

    @Test
    void bookingReturns201AndPersistsConfirmedAppointment() throws Exception {
        mockMvc.perform(post("/api/v1/appointments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookingJson(1, 2, 1, "2026-12-21T10:20:00+07:00")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.customerId").value(1))
                .andExpect(jsonPath("$.vehicleId").value(1))
                .andExpect(jsonPath("$.dealershipId").value(1))
                .andExpect(jsonPath("$.serviceTypeId").value(2))
                .andExpect(jsonPath("$.technicianId").value(1))
                .andExpect(jsonPath("$.serviceBayId").value(1))
                .andExpect(jsonPath("$.startTime").value("2026-12-21T03:20:00Z"))
                .andExpect(jsonPath("$.endTime").value("2026-12-21T04:50:00Z"))
                .andExpect(jsonPath("$.status").value("CONFIRMED"));

        assertThat(appointmentRepository.count()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "select start_time from appointments", LocalDateTime.class))
                .isEqualTo(LocalDateTime.of(2026, 12, 21, 3, 20));
        assertThat(jdbcTemplate.queryForObject(
                "select end_time from appointments", LocalDateTime.class))
                .isEqualTo(LocalDateTime.of(2026, 12, 21, 4, 50));
    }

    @Test
    void backToBackBookingsAreAllowed() throws Exception {
        mockMvc.perform(post("/api/v1/appointments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookingJson(1, 2, 1, "2026-12-21T10:00:00+07:00")))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/appointments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookingJson(1, 2, 1, "2026-12-21T11:30:00+07:00")))
                .andExpect(status().isCreated());

        assertThat(appointmentRepository.count()).isEqualTo(2);
    }

    @Test
    void overlappingBookingReturns409() throws Exception {
        mockMvc.perform(post("/api/v1/appointments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookingJson(1, 2, 1, "2026-12-21T10:00:00+07:00")))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/appointments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookingJson(1, 2, 1, "2026-12-21T10:30:00+07:00")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("APPOINTMENT_CONFLICT"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());

        assertThat(appointmentRepository.count()).isEqualTo(1);
    }

    @Test
    void bookingWhenAllBaysAreBusyReturns409() throws Exception {
        LocalDateTime start = LocalDateTime.of(2026, 12, 21, 3, 0);
        insertAppointment(2, 1, start);
        insertAppointment(3, 2, start);

        mockMvc.perform(post("/api/v1/appointments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookingJson(1, 2, 1, "2026-12-21T10:00:00+07:00")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("APPOINTMENT_CONFLICT"));
    }

    @Test
    void bookingWithMissingVehicleIdReturnsValidationError() throws Exception {
        mockMvc.perform(post("/api/v1/appointments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"serviceTypeId":2,"dealershipId":1,"startTime":"2026-12-21T10:00:00+07:00"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.details[0]").value(containsString("vehicleId")));
    }

    @Test
    void traceIdIsGeneratedByServerTracingNotClientHeader() throws Exception {
        mockMvc.perform(post("/api/v1/appointments")
                        .header("X-Request-Id", "client-supplied")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"serviceTypeId":2,"dealershipId":1,"startTime":"2026-12-21T10:00:00+07:00"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.traceId").value(matchesPattern("[0-9a-f]{32}")))
                .andExpect(jsonPath("$.traceId").value(not("client-supplied")));
    }

    @Test
    void bookingWithUnknownVehicleReturns404() throws Exception {
        mockMvc.perform(post("/api/v1/appointments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookingJson(9999, 2, 1, "2026-12-21T10:00:00+07:00")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void availabilityReturnsQualifiedTechniciansAndFreeBays() throws Exception {
        mockMvc.perform(get("/api/v1/dealerships/1/availability")
                        .param("serviceTypeId", "2")
                        .param("startTime", "2026-12-21T10:20:00+07:00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(true))
                .andExpect(jsonPath("$.requiredDurationMinutes").value(90))
                .andExpect(jsonPath("$.availableTechnicians.length()").value(1))
                .andExpect(jsonPath("$.availableTechnicians[0].id").value(1))
                .andExpect(jsonPath("$.availableTechnicians[0].fullName").value("Nguyen Van Binh"))
                .andExpect(jsonPath("$.availableServiceBays.length()").value(2))
                .andExpect(jsonPath("$.availableServiceBays[0].id").value(1))
                .andExpect(jsonPath("$.availableServiceBays[1].id").value(2));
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
