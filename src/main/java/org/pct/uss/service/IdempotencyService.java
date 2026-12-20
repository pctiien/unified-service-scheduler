package org.pct.uss.service;

/**
 * Generic idempotency Template Method / orchestrator.
 *
 * <p>The fixed algorithm is: validate key, compute payload hash, read an existing
 * result, execute the write in a transaction, attach the result, and replay/conflict
 * on duplicate-key races. Command-specific steps are supplied by an
 * {@link IdempotencyHandler} Strategy.</p>
 */
public interface IdempotencyService {

    <C extends IdempotentCommand, R> R execute(
            String idempotencyKey,
            C command,
            IdempotencyHandler<C, R> handler
    );
}
