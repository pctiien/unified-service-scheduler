package org.pct.uss;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pct.uss.repository.AppointmentRepository;
import org.pct.uss.repository.IdempotencyKeyRepository;
import org.pct.uss.support.AbstractIntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
class ObservabilityIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    MockMvc mockMvc;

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
    void bookingAvailabilityAndReplayMetricsAreExposedOnPrometheusEndpoint() throws Exception {
        String payload = """
                {"vehicleId":1,"serviceTypeId":2,"dealershipId":1,"startTime":"2026-12-21T10:20:00+07:00"}
                """;

        mockMvc.perform(post("/api/v1/appointments")
                        .header("Idempotency-Key", "metrics-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/appointments")
                        .header("Idempotency-Key", "metrics-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/appointments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isConflict());

        mockMvc.perform(get("/api/v1/dealerships/1/availability")
                        .param("serviceTypeId", "2")
                        .param("startTime", "2026-12-21T10:20:00+07:00"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(
                        "appointments_bookings_total{outcome=\"success\"")))
                .andExpect(content().string(containsString(
                        "appointments_bookings_total{outcome=\"conflict\"")))
                .andExpect(content().string(containsString(
                        "appointments_booking_duration_seconds_count")))
                .andExpect(content().string(containsString("appointments_availability_requests_total")))
                .andExpect(content().string(containsString(
                        "appointments_availability_duration_seconds_count")))
                .andExpect(content().string(containsString(
                        "appointments_booking_duration_seconds_bucket")))
                .andExpect(content().string(containsString(
                        "appointments_availability_duration_seconds_bucket")))
                .andExpect(content().string(containsString(
                        "http_server_requests_seconds_bucket")))
                .andExpect(content().string(containsString("appointments_idempotent_replays_total")));
    }

    private void cleanDatabase() {
        idempotencyKeyRepository.deleteAllInBatch();
        appointmentRepository.deleteAllInBatch();
    }
}
