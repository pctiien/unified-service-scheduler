package org.pct.uss.service;

import java.util.Optional;
import org.pct.uss.service.dto.IdempotencyLookup;

/**
 * Command-specific Strategy for the generic idempotency flow.
 *
 * <p>The generic {@link IdempotencyService} owns validation and replay/mismatch
 * decisions; transaction boundaries live in {@link IdempotencyTransactionService}.
 * Implementations provide only the details that differ by command type, such as how
 * to hash it, where its idempotency record lives, and how to execute the actual
 * business operation.</p>
 */
public interface IdempotencyHandler<C extends IdempotentCommand, R> {

    /**
     * Returns a deterministic hash of the command payload, excluding the idempotency key.
     * Called before any lookup or write so the same key with a different payload can be
     * distinguished from a genuine replay.
     */
    String requestHash(C command);

    /**
     * Reads a previously committed idempotency record. The generic service compares the
     * stored hash with the new request hash and decides replay versus conflict.
     */
    Optional<IdempotencyLookup<R>> find(String idempotencyKey);

    /**
     * Persists a reservation for the key inside the write transaction. Must surface a
     * duplicate-key failure when another request already owns the key; this is what
     * serializes concurrent same-key requests.
     */
    void reserve(String idempotencyKey, String requestHash);

    /**
     * Links the successful business result to the reserved key inside the same write
     * transaction. A failure here rolls back both the result and the reservation.
     */
    void attach(String idempotencyKey, R result);

    /**
     * Executes the real business operation. It runs inside the idempotency write
     * transaction, so an inner transactional command handler joins that transaction.
     */
    R perform(C command);
}
