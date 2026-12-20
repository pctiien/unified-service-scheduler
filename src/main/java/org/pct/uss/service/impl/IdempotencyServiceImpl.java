package org.pct.uss.service.impl;

import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.pct.uss.exception.IdempotencyConflictException;
import org.pct.uss.exception.RequestValidationException;
import org.pct.uss.service.IdempotencyHandler;
import org.pct.uss.service.IdempotencyService;
import org.pct.uss.service.IdempotencyTransactionService;
import org.pct.uss.service.IdempotentCommand;
import org.pct.uss.service.dto.IdempotencyLookup;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * Non-transactional idempotency orchestrator. Transaction boundaries live in
 * {@link IdempotencyTransactionService}; this class must not become transactional
 * because it catches a duplicate-key failure after the write transaction has rolled
 * back and then performs a fresh lookup.
 */
@Service
@RequiredArgsConstructor
public class IdempotencyServiceImpl implements IdempotencyService {

    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 64;

    private final IdempotencyTransactionService transactionService;

    @Override
    public <C extends IdempotentCommand, R> R execute(
            String idempotencyKey,
            C command,
            IdempotencyHandler<C, R> handler
    ) {
        if (idempotencyKey == null) {
            return transactionService.execute(command, handler);
        }

        validateIdempotencyKey(idempotencyKey);
        String requestHash = handler.requestHash(command);

        Optional<IdempotencyLookup<R>> existing = transactionService.find(idempotencyKey, handler);
        if (existing.isPresent()) {
            return replayOrConflict(existing.get(), requestHash);
        }

        try {
            return transactionService.execute(idempotencyKey, requestHash, command, handler);
        } catch (DataIntegrityViolationException exception) {
            // The write transaction is already rolled back. Re-read the committed
            // winner in a fresh read transaction to distinguish replay from payload
            // mismatch; if no winner exists, this was some other constraint failure.
            Optional<IdempotencyLookup<R>> winner = transactionService.find(idempotencyKey, handler);
            if (winner.isPresent()) {
                return replayOrConflict(winner.get(), requestHash);
            }
            throw exception;
        }
    }

    private <R> R replayOrConflict(IdempotencyLookup<R> lookup, String requestHash) {
        if (!lookup.requestHash().equals(requestHash)) {
            throw new IdempotencyConflictException(
                    "Idempotency key was already used with a different request payload");
        }
        return lookup.result();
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
