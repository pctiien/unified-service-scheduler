package org.pct.uss.service.impl;

import java.util.Optional;
import org.pct.uss.service.IdempotencyHandler;
import org.pct.uss.service.IdempotencyOperationExecutor;
import org.pct.uss.service.IdempotentCommand;
import org.pct.uss.service.dto.IdempotencyLookup;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Default operation executor for the idempotency Template Method. Each operation uses a
 * separate Spring transaction (read-only for lookup, {@code REQUIRES_NEW} for writes)
 * so the orchestrator can re-read the committed winner after a rollback.
 */
@Service
public class IdempotencyOperationExecutorImpl implements IdempotencyOperationExecutor {

    @Override
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public <C extends IdempotentCommand, R> Optional<IdempotencyLookup<R>> find(
            C command,
            IdempotencyHandler<C, R> handler
    ) {
        // Read in a fresh read-only transaction so stored lookups are not affected by
        // a caller transaction that may hold a stale snapshot.
        return handler.find(command);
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
            C command,
            String requestHash,
            IdempotencyHandler<C, R> handler
    ) {
        // Order matters: reserve first so a concurrent same-key request blocks on the
        // primary key before either request reaches the business write. A failure in
        // perform/attach rolls back the reservation with the business transaction.
        handler.reserve(command, requestHash);
        R result = handler.perform(command);
        handler.attach(command, result);
        return result;
    }
}
