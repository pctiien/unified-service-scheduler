package org.pct.uss.metrics;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Cross-cutting metrics for the appointment use cases. Tags use low-cardinality outcome
 * values so the metrics remain safe for Prometheus.
 */
@Component
@RequiredArgsConstructor
public class AppointmentMetrics {

    private static final String BOOKINGS = "appointments.bookings";
    private static final String BOOKING_DURATION = "appointments.booking.duration";
    private static final String AVAILABILITY_REQUESTS = "appointments.availability.requests";
    private static final String AVAILABILITY_DURATION = "appointments.availability.duration";
    private static final String IDEMPOTENT_REPLAYS = "appointments.idempotent.replays";

    private final MeterRegistry meterRegistry;

    public void recordBooking(String outcome, long durationNanos) {
        meterRegistry.counter(BOOKINGS, "outcome", outcome).increment();
        meterRegistry.timer(BOOKING_DURATION, "outcome", outcome)
                .record(Duration.ofNanos(durationNanos));
    }

    public void recordAvailability(boolean available, long durationNanos) {
        String availableTag = Boolean.toString(available);
        meterRegistry.counter(AVAILABILITY_REQUESTS, "available", availableTag).increment();
        meterRegistry.timer(AVAILABILITY_DURATION, "available", availableTag)
                .record(Duration.ofNanos(durationNanos));
    }

    public void recordIdempotentReplay() {
        meterRegistry.counter(IDEMPOTENT_REPLAYS).increment();
    }
}
