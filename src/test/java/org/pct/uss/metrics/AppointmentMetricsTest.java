package org.pct.uss.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class AppointmentMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final AppointmentMetrics metrics = new AppointmentMetrics(registry);

    @Test
    void givenBookingOutcome_whenRecordBooking_thenIncrementsCounterAndRecordsDuration() {
        // given
        long durationNanos = 2_000_000L;

        // when
        metrics.recordBooking("success", durationNanos);

        // then
        assertThat(registry.get("appointments.bookings")
                .tag("outcome", "success")
                .counter()
                .count()).isEqualTo(1.0);
        Timer timer = registry.get("appointments.booking.duration")
                .tag("outcome", "success")
                .timer();
        assertThat(timer.count()).isEqualTo(1);
        assertThat(timer.totalTime(TimeUnit.NANOSECONDS))
                .isEqualTo(durationNanos);
    }

    @Test
    void givenAvailabilityResult_whenRecordAvailability_thenIncrementsCounterAndRecordsDuration() {
        // given
        long durationNanos = 3_000_000L;

        // when
        metrics.recordAvailability(false, durationNanos);

        // then
        assertThat(registry.get("appointments.availability.requests")
                .tag("available", "false")
                .counter()
                .count()).isEqualTo(1.0);
        Timer timer = registry.get("appointments.availability.duration")
                .tag("available", "false")
                .timer();
        assertThat(timer.count()).isEqualTo(1);
        assertThat(timer.totalTime(TimeUnit.NANOSECONDS))
                .isEqualTo(durationNanos);
    }

    @Test
    void givenReplay_whenRecordIdempotentReplay_thenIncrementsCounter() {
        // given
        // no setup beyond the registry-backed metrics component

        // when
        metrics.recordIdempotentReplay();

        // then
        assertThat(registry.get("appointments.idempotent.replays")
                .counter()
                .count()).isEqualTo(1.0);
    }
}
