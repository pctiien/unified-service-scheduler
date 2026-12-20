package org.pct.uss.service;

import org.pct.uss.service.dto.BookingCommand;
import org.pct.uss.service.dto.BookingResult;

/**
 * Pure transactional booking core. Idempotency is handled by the outer
 * {@link BookingService} stack; this service only resolves resources, locks them,
 * re-checks overlap, and persists the appointment.
 */
public interface BookingCoreService {

    BookingResult book(BookingCommand request);
}
