package org.pct.uss.api.error;

import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.pct.uss.application.exception.AppointmentConflictException;
import org.pct.uss.application.exception.ResourceNotFoundException;
import org.pct.uss.observability.RequestIdFilter;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler {

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> handleValidation(MethodArgumentNotValidException exception) {
        List<ApiError.FieldViolation> details = exception.getBindingResult().getFieldErrors().stream()
                .map(error -> new ApiError.FieldViolation(error.getField(), error.getDefaultMessage()))
                .toList();
        return ResponseEntity.badRequest().body(ApiError.of(
                ApiErrorCode.VALIDATION_ERROR, "Request validation failed", traceId(), details));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiError> handleNotFound(ResourceNotFoundException exception) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(
                ApiError.of(ApiErrorCode.NOT_FOUND, exception.getMessage(), traceId()));
    }

    @ExceptionHandler(AppointmentConflictException.class)
    public ResponseEntity<ApiError> handleConflict(AppointmentConflictException exception) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(
                ApiError.of(ApiErrorCode.APPOINTMENT_CONFLICT, exception.getMessage(), traceId()));
    }

    @ExceptionHandler({
            HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class
    })
    public ResponseEntity<ApiError> handleBadRequest(Exception exception) {
        return ResponseEntity.badRequest().body(
                ApiError.of(ApiErrorCode.VALIDATION_ERROR, "Invalid request", traceId()));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleUnexpected(Exception exception) {
        log.error("Unexpected error while handling request", exception);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(
                ApiError.of(ApiErrorCode.INTERNAL_ERROR, "Unexpected error", traceId()));
    }

    private String traceId() {
        return MDC.get(RequestIdFilter.TRACE_ID_MDC_KEY);
    }
}
