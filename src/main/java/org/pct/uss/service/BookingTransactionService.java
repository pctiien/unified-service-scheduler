package org.pct.uss.service;

import org.pct.uss.service.dto.BookingCommand;
import org.pct.uss.service.dto.BookingResult;

/**
 * Pure transactional booking logic. Idempotency is handled by the outer idempotency
 * service; this service only resolves resources, locks them, re-checks overlap, and
 * persists the appointment.
 */
public interface BookingTransactionService {

    BookingResult book(BookingCommand request);
}
