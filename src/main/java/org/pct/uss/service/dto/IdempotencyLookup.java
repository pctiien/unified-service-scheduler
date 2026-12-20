package org.pct.uss.service.dto;

public record IdempotencyLookup<R>(
        String requestHash,
        R result
) {
}
