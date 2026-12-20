package org.pct.uss.service.impl;

import lombok.RequiredArgsConstructor;
import org.pct.uss.exception.AppointmentConflictException;
import org.pct.uss.exception.IdempotencyConflictException;
import org.pct.uss.service.BookingService;
import org.pct.uss.service.IdempotencyService;
import org.pct.uss.service.dto.BookingCommand;
import org.pct.uss.service.dto.BookingResult;
import org.springframework.stereotype.Service;

/**
 * Outer booking service. It only composes the generic idempotency flow with the
 * booking-specific handler and translates generic idempotency conflicts into the
 * booking API's existing conflict exception.
 */
@Service
@RequiredArgsConstructor
public class BookingIdempotencyService implements BookingService {

    private final IdempotencyService idempotencyService;
    private final BookingIdempotencyHandler bookingIdempotencyHandler;

    @Override
    public BookingResult book(BookingCommand request, String idempotencyKey) {
        try {
            return idempotencyService.execute(idempotencyKey, request, bookingIdempotencyHandler);
        } catch (IdempotencyConflictException exception) {
            throw new AppointmentConflictException(exception.getMessage());
        }
    }
}
