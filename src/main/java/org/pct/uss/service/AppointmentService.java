package org.pct.uss.service;

import java.time.OffsetDateTime;
import java.util.List;
import org.pct.uss.service.dto.BookingResult;

/**
 * Appointment read and cancellation use cases. Booking creation lives in
 * {@link BookingService}; this service has no idempotency or locking concerns beyond
 * changing the appointment status.
 */
public interface AppointmentService {

    BookingResult get(Long id);

    List<BookingResult> list(Long dealershipId, OffsetDateTime from, OffsetDateTime to);

    void cancel(Long id);
}
