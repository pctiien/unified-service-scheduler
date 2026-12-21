package org.pct.uss.service.impl;

import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.pct.uss.exception.IdempotencyConflictException;
import org.pct.uss.exception.RequestValidationException;
import org.pct.uss.service.IdempotencyHandler;
import org.pct.uss.service.IdempotencyService;
import org.pct.uss.service.IdempotencyOperationExecutor;
import org.pct.uss.service.IdempotentCommand;
import org.pct.uss.service.dto.IdempotencyLookup;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * Non-transactional idempotency orchestrator. Read/write operations run through
 * {@link IdempotencyOperationExecutor}; this class must not become transactional
 * because it catches a duplicate-key failure after the write transaction has rolled
 * back and then performs a fresh lookup.
 */
@Service
@RequiredArgsConstructor
public class IdempotencyServiceImpl implements IdempotencyService {

    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 64;

    private final IdempotencyOperationExecutor operationExecutor;

    @Override
    public <C extends IdempotentCommand, R> R execute(
            C command,
            IdempotencyHandler<C, R> handler
    ) {
        String idempotencyKey = command.idempotencyKey();
        if (idempotencyKey == null) {
            return operationExecutor.execute(command, handler);
        }

        validateIdempotencyKey(idempotencyKey);
        String requestHash = handler.requestHash(command);

        Optional<IdempotencyLookup<R>> existing = operationExecutor.find(command, handler);
        if (existing.isPresent()) {
            return replayOrConflict(command, handler, existing.get(), requestHash);
        }

        try {
            return operationExecutor.execute(command, requestHash, handler);
        } catch (DataIntegrityViolationException exception) {
            // The write transaction is already rolled back. Re-read the committed
            // winner in a fresh read transaction to distinguish replay from payload
            // mismatch; if no winner exists, this was some other constraint failure.
            Optional<IdempotencyLookup<R>> winner = operationExecutor.find(command, handler);
            if (winner.isPresent()) {
                return replayOrConflict(command, handler, winner.get(), requestHash);
            }
            throw exception;
        }
    }

    private <C extends IdempotentCommand, R> R replayOrConflict(
            C command,
            IdempotencyHandler<C, R> handler,
            IdempotencyLookup<R> lookup,
            String requestHash
    ) {
        if (!lookup.requestHash().equals(requestHash)) {
            throw new IdempotencyConflictException(
                    "Idempotency key was already used with a different request payload");
        }
        handler.onReplay(command);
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
