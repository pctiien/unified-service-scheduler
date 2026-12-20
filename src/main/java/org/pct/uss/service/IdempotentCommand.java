package org.pct.uss.service;

/**
 * Marker interface for commands that can be executed through the generic
 * idempotency service. Command-specific hashing and persistence live in an
 * {@link IdempotencyHandler} Strategy implementation.
 */
public interface IdempotentCommand {
}
