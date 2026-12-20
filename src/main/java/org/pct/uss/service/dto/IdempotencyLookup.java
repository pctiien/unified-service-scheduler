package org.pct.uss.service.dto;

public record IdempotencyLookup(
        String requestHash,
        BookingResult bookingResult
) {
}
