package org.pct.uss.service.impl;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.pct.uss.repository.IdempotencyKeyRepository;
import org.pct.uss.service.BookingTransactionService;
import org.pct.uss.service.IdempotencyHandler;
import org.pct.uss.service.dto.BookingCommand;
import org.pct.uss.service.dto.BookingResult;
import org.pct.uss.service.dto.IdempotencyLookup;
import org.springframework.stereotype.Service;

/**
 * Booking-specific Strategy for the generic idempotency flow.
 *
 * <p>This is the only booking-aware idempotency class: it knows the booking command
 * hash, how to map a stored appointment, and how to reserve/attach the booking
 * idempotency row. The generic service and the booking transaction service know
 * nothing about each other.</p>
 */
@Service
@RequiredArgsConstructor
public class BookingIdempotencyHandler implements IdempotencyHandler<BookingCommand, BookingResult> {

    private static final String HASH_ALGORITHM = "SHA-256";

    private final BookingTransactionService bookingTransactionService;
    private final IdempotencyKeyRepository idempotencyKeyRepository;

    @Override
    public String requestHash(BookingCommand request) {
        // Normalize startTime to an Instant so equivalent offsets produce the same hash.
        String canonical = "v1|"
                + request.vehicleId() + "|"
                + request.serviceTypeId() + "|"
                + request.dealershipId() + "|"
                + request.startTime().toInstant();
        return sha256Hex(canonical);
    }

    @Override
    public Optional<IdempotencyLookup<BookingResult>> find(String idempotencyKey) {
        // The caller runs this lookup inside a read-only transaction, so mapping the
        // stored appointment to BookingResult happens before the persistence context closes.
        return idempotencyKeyRepository.findById(idempotencyKey)
                .map(key -> new IdempotencyLookup<>(
                        key.getRequestHash(),
                        BookingResult.from(key.getAppointment())));
    }

    @Override
    public void reserve(String idempotencyKey, String requestHash) {
        // Native INSERT is required: IdempotencyKey has a client-assigned PK, so JPA
        // save() would treat it as detached and use merge() instead of surfacing the
        // primary-key conflict that serializes concurrent same-key requests.
        idempotencyKeyRepository.insertReservation(idempotencyKey, requestHash);
    }

    @Override
    public void attach(String idempotencyKey, BookingResult result) {
        // Native UPDATE links the reservation to the appointment in the same write
        // transaction; if this fails, the reservation rolls back too.
        idempotencyKeyRepository.attachAppointment(idempotencyKey, result.id());
    }

    @Override
    public BookingResult perform(BookingCommand command) {
        // Pure booking core; its @Transactional method joins the idempotency write
        // transaction started by IdempotencyTransactionService.
        return bookingTransactionService.book(command);
    }

    private String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance(HASH_ALGORITHM);
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }
}
