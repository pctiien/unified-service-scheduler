package org.pct.uss.service;

/**
 * Contract for commands that can go through the generic idempotency flow.
 *
 * <p>The idempotency key is request metadata and belongs to the command, not to a
 * separate service method parameter. Handlers derive stored-key operations from
 * {@link #idempotencyKey()}; the payload hash must exclude this value.</p>
 */
public interface IdempotentCommand {

    String idempotencyKey();
}
