package org.pct.uss.service;

import java.util.Optional;
import org.pct.uss.service.dto.IdempotencyLookup;

/**
 * Executes the read/write operations used by the idempotency Template Method.
 *
 * <p>Kept as a separate Spring bean so the method-level {@code @Transactional}
 * boundaries apply through the proxy. The separation lets {@link IdempotencyService}
 * stay non-transactional and catch a duplicate-key failure after a write attempt has
 * rolled back.</p>
 */
public interface IdempotencyOperationExecutor {

    <C extends IdempotentCommand, R> Optional<IdempotencyLookup<R>> find(
            C command,
            IdempotencyHandler<C, R> handler
    );

    <C extends IdempotentCommand, R> R execute(
            C command,
            IdempotencyHandler<C, R> handler
    );

    <C extends IdempotentCommand, R> R execute(
            C command,
            String requestHash,
            IdempotencyHandler<C, R> handler
    );
}
