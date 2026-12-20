package org.pct.uss.service;

import java.util.Optional;
import org.pct.uss.service.dto.IdempotencyLookup;

/**
 * Transactional boundary for idempotency operations.
 *
 * <p>Kept separate from the non-transactional {@link IdempotencyService} orchestrator
 * so a duplicate-key failure can roll back a write attempt and be re-read without
 * poisoning a caller transaction.</p>
 */
public interface IdempotencyTransactionService {

    <C extends IdempotentCommand, R> Optional<IdempotencyLookup<R>> find(
            String idempotencyKey,
            IdempotencyHandler<C, R> handler
    );

    <C extends IdempotentCommand, R> R execute(
            C command,
            IdempotencyHandler<C, R> handler
    );

    <C extends IdempotentCommand, R> R execute(
            String idempotencyKey,
            String requestHash,
            C command,
            IdempotencyHandler<C, R> handler
    );
}
