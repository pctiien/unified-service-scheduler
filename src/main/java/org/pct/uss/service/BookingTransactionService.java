package org.pct.uss.service;

import org.pct.uss.service.dto.BookingCommand;
import org.pct.uss.service.dto.BookingResult;

/**
 * Internal transactional booking write. The public {@link BookingService} orchestrates
 * idempotency around this boundary so a duplicate idempotency key can be handled after
 * the booking transaction has rolled back.
 */
public interface BookingTransactionService {

    BookingResult book(BookingCommand request, String idempotencyKey, String requestHash);
}
