package org.pct.uss.service.impl;

import java.util.Optional;
import org.pct.uss.service.IdempotencyHandler;
import org.pct.uss.service.IdempotencyTransactionService;
import org.pct.uss.service.IdempotentCommand;
import org.pct.uss.service.dto.IdempotencyLookup;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Declarative transaction boundary for the idempotency algorithm. Each operation uses
 * {@code REQUIRES_NEW} so the write attempt can roll back and be re-read independently
 * of any caller transaction.
 */
@Service
public class IdempotencyTransactionServiceImpl implements IdempotencyTransactionService {

    @Override
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public <C extends IdempotentCommand, R> Optional<IdempotencyLookup<R>> find(
            String idempotencyKey,
            IdempotencyHandler<C, R> handler
    ) {
        // Read in a fresh read-only transaction so stored lookups are not affected by
        // a caller transaction that may hold a stale snapshot.
        return handler.find(idempotencyKey);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public <C extends IdempotentCommand, R> R execute(
            C command,
            IdempotencyHandler<C, R> handler
    ) {
        return handler.perform(command);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public <C extends IdempotentCommand, R> R execute(
            String idempotencyKey,
            String requestHash,
            C command,
            IdempotencyHandler<C, R> handler
    ) {
        // Order matters: reserve first so a concurrent same-key request blocks on the
        // primary key before either request reaches the business write. A failure in
        // perform/attach rolls back the reservation with the business transaction.
        handler.reserve(idempotencyKey, requestHash);
        R result = handler.perform(command);
        handler.attach(idempotencyKey, result);
        return result;
    }
}
