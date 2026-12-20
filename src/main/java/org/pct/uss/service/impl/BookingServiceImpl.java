package org.pct.uss.service.impl;

import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.pct.uss.exception.AppointmentConflictException;
import org.pct.uss.exception.RequestValidationException;
import org.pct.uss.service.BookingService;
import org.pct.uss.service.BookingTransactionService;
import org.pct.uss.service.IdempotencyService;
import org.pct.uss.service.dto.BookingCommand;
import org.pct.uss.service.dto.BookingResult;
import org.pct.uss.service.dto.IdempotencyLookup;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class BookingServiceImpl implements BookingService {

    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 64;

    private final BookingTransactionService bookingTransactionService;
    private final IdempotencyService idempotencyService;

    @Override
    public BookingResult book(BookingCommand request, String idempotencyKey) {
        if (idempotencyKey == null) {
            return bookingTransactionService.book(request, null, null);
        }

        validateIdempotencyKey(idempotencyKey);
        String requestHash = idempotencyService.hash(request);

        Optional<IdempotencyLookup> existing = idempotencyService.find(idempotencyKey);
        if (existing.isPresent()) {
            return replayOrConflict(existing.get(), requestHash);
        }

        try {
            return bookingTransactionService.book(request, idempotencyKey, requestHash);
        } catch (DataIntegrityViolationException exception) {
            Optional<IdempotencyLookup> winner = idempotencyService.find(idempotencyKey);
            if (winner.isPresent()) {
                return replayOrConflict(winner.get(), requestHash);
            }
            throw exception;
        }
    }

    private BookingResult replayOrConflict(IdempotencyLookup lookup, String requestHash) {
        if (!lookup.requestHash().equals(requestHash)) {
            throw new AppointmentConflictException(
                    "Idempotency key was already used with a different request payload");
        }
        return lookup.bookingResult();
    }

    private void validateIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey.isBlank()) {
            throw new RequestValidationException("Idempotency-Key must not be blank");
        }
        if (idempotencyKey.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new RequestValidationException(
                    "Idempotency-Key must be at most " + MAX_IDEMPOTENCY_KEY_LENGTH + " characters");
        }
    }
}
