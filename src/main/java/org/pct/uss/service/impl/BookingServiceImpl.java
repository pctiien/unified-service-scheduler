package org.pct.uss.service.impl;

import lombok.extern.slf4j.Slf4j;
import org.pct.uss.exception.AppointmentConflictException;
import org.pct.uss.exception.IdempotencyConflictException;
import org.pct.uss.exception.RequestValidationException;
import org.pct.uss.exception.ResourceNotFoundException;
import org.pct.uss.metrics.TrackBooking;
import org.pct.uss.service.BookingService;
import org.pct.uss.service.IdempotencyHandler;
import org.pct.uss.service.IdempotencyService;
import org.pct.uss.service.dto.BookingCommand;
import org.pct.uss.service.dto.BookingResult;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

/**
 * Booking use-case entry point. It composes the generic idempotency flow with the
 * booking-specific handler, translates generic idempotency conflicts, and emits
 * booking outcome logs. Metrics are recorded outside this class by
 * {@link org.pct.uss.metrics.MetricsAspect}.
 */
@Slf4j
@Service
public class BookingServiceImpl implements BookingService {

    private final IdempotencyService idempotencyService;
    private final IdempotencyHandler<BookingCommand, BookingResult> bookingIdempotencyHandler;

    public BookingServiceImpl(
            IdempotencyService idempotencyService,
            @Qualifier("bookingIdempotencyHandler")
            IdempotencyHandler<BookingCommand, BookingResult> bookingIdempotencyHandler
    ) {
        this.idempotencyService = idempotencyService;
        this.bookingIdempotencyHandler = bookingIdempotencyHandler;
    }

    @Override
    @TrackBooking
    public BookingResult book(BookingCommand request) {
        try {
            BookingResult result = idempotencyService.execute(request, bookingIdempotencyHandler);
            log.info("booking_succeeded appointmentId={} dealershipId={}",
                    result.id(), result.dealershipId());
            return result;
        } catch (IdempotencyConflictException exception) {
            log.warn("booking_conflict reason=idempotency_payload_mismatch dealershipId={}",
                    request.dealershipId());
            throw new AppointmentConflictException(exception.getMessage());
        } catch (AppointmentConflictException exception) {
            log.warn("booking_conflict reason={} dealershipId={}",
                    exception.getMessage(), request.dealershipId());
            throw exception;
        } catch (RequestValidationException exception) {
            log.warn("booking_validation_error reason={}", exception.getMessage());
            throw exception;
        } catch (ResourceNotFoundException exception) {
            log.warn("booking_not_found reason={}", exception.getMessage());
            throw exception;
        } catch (RuntimeException exception) {
            log.error("booking_error dealershipId={}", request.dealershipId(), exception);
            throw exception;
        }
    }
}
