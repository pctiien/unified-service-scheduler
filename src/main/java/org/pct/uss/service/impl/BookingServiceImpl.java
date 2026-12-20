package org.pct.uss.service.impl;

import org.pct.uss.exception.AppointmentConflictException;
import org.pct.uss.exception.IdempotencyConflictException;
import org.pct.uss.service.BookingService;
import org.pct.uss.service.IdempotencyHandler;
import org.pct.uss.service.IdempotencyService;
import org.pct.uss.service.dto.BookingCommand;
import org.pct.uss.service.dto.BookingResult;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

/**
 * Booking use-case entry point. It only composes the generic idempotency flow with
 * the booking-specific handler and translates generic idempotency conflicts into the
 * booking API's existing conflict exception.
 */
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
    public BookingResult book(BookingCommand request) {
        try {
            return idempotencyService.execute(request, bookingIdempotencyHandler);
        } catch (IdempotencyConflictException exception) {
            throw new AppointmentConflictException(exception.getMessage());
        }
    }
}
