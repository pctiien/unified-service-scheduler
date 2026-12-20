package org.pct.uss.domain.rule;

import java.time.LocalDateTime;

/**
 * A half-open time interval [start, end). Two intervals overlap when each one
 * starts before the other ends; touching endpoints do not overlap.
 */
public record TimeInterval(LocalDateTime start, LocalDateTime end) {

    public TimeInterval {
        if (start == null || end == null) {
            throw new IllegalArgumentException("start and end must not be null");
        }
        if (!end.isAfter(start)) {
            throw new IllegalArgumentException("end must be after start");
        }
    }

    public static TimeInterval of(LocalDateTime start, int durationMinutes) {
        if (durationMinutes <= 0) {
            throw new IllegalArgumentException("durationMinutes must be positive");
        }
        return new TimeInterval(start, start.plusMinutes(durationMinutes));
    }

    public boolean overlaps(TimeInterval other) {
        if (other == null) {
            throw new IllegalArgumentException("other must not be null");
        }
        return start.isBefore(other.end) && other.start.isBefore(end);
    }
}
