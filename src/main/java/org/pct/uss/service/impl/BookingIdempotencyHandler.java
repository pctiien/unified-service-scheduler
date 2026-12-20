package org.pct.uss.service.impl;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.pct.uss.metrics.AppointmentMetrics;
import org.pct.uss.repository.IdempotencyKeyRepository;
import org.pct.uss.service.BookingCoreService;
import org.pct.uss.service.IdempotencyHandler;
import org.pct.uss.service.dto.BookingCommand;
import org.pct.uss.service.dto.BookingResult;
import org.pct.uss.service.dto.IdempotencyLookup;
import org.springframework.stereotype.Service;

/**
 * Booking-specific Strategy for the generic idempotency flow.
 *
 * <p>This is the only booking-aware idempotency component: it knows the booking
 * command hash, how to map a stored appointment, and how to reserve/attach the booking
 * idempotency row. The generic service and the pure booking core know nothing about
 * each other.</p>
 */
@Slf4j
@Service("bookingIdempotencyHandler")
@RequiredArgsConstructor
public class BookingIdempotencyHandler implements IdempotencyHandler<BookingCommand, BookingResult> {

    private static final String HASH_ALGORITHM = "SHA-256";

    private final BookingCoreService bookingCoreService;
    private final IdempotencyKeyRepository idempotencyKeyRepository;
    private final AppointmentMetrics appointmentMetrics;

    @Override
    public String requestHash(BookingCommand request) {
        // The idempotency key is request metadata and is deliberately excluded from the
        // payload hash. Normalize startTime to an Instant so equivalent offsets match.
        String canonical = "v1|"
                + request.vehicleId() + "|"
                + request.serviceTypeId() + "|"
                + request.dealershipId() + "|"
                + request.startTime().toInstant();
        return sha256Hex(canonical);
    }

    @Override
    public Optional<IdempotencyLookup<BookingResult>> find(BookingCommand command) {
        // The caller runs this lookup inside a read-only transaction, so mapping the
        // stored appointment to BookingResult happens before the persistence context closes.
        return idempotencyKeyRepository.findById(command.idempotencyKey())
                .map(key -> new IdempotencyLookup<>(
                        key.getRequestHash(),
                        BookingResult.from(key.getAppointment())));
    }

    @Override
    public void reserve(BookingCommand command, String requestHash) {
        // Native INSERT is required: IdempotencyKey has a client-assigned PK, so JPA
        // save() would treat it as detached and use merge() instead of surfacing the
        // primary-key conflict that serializes concurrent same-key requests.
        idempotencyKeyRepository.insertReservation(command.idempotencyKey(), requestHash);
    }

    @Override
    public void attach(BookingCommand command, BookingResult result) {
        // This appointment link is what replay reads to rebuild the stored BookingResult.
        // It is updated in the same write transaction so a failure rolls back both sides.
        idempotencyKeyRepository.attachAppointment(command.idempotencyKey(), result.id());
    }

    @Override
    public void onReplay(BookingCommand command) {
        appointmentMetrics.recordIdempotentReplay();
        log.info("idempotent_replay key={}", command.idempotencyKey());
    }

    @Override
    public BookingResult perform(BookingCommand command) {
        // Pure booking core; its @Transactional method joins the idempotency write
        // transaction started by IdempotencyOperationExecutor.
        return bookingCoreService.book(command);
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
