package org.pct.uss.api.error;

import java.util.List;

public record ApiError(
        String code,
        String message,
        String traceId,
        List<FieldViolation> details
) {

    public record FieldViolation(String field, String message) {
    }

    public static ApiError of(ApiErrorCode code, String message, String traceId) {
        return new ApiError(code.name(), message, traceId, List.of());
    }

    public static ApiError of(
            ApiErrorCode code,
            String message,
            String traceId,
            List<FieldViolation> details
    ) {
        return new ApiError(code.name(), message, traceId, details);
    }
}
