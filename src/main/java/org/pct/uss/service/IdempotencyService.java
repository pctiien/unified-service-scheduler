package org.pct.uss.service;

import java.util.Optional;
import org.pct.uss.domain.model.Appointment;
import org.pct.uss.service.dto.BookingCommand;
import org.pct.uss.service.dto.IdempotencyLookup;

public interface IdempotencyService {

    String hash(BookingCommand request);

    Optional<IdempotencyLookup> find(String idempotencyKey);

    void reserve(String idempotencyKey, String requestHash);

    void attach(String idempotencyKey, Appointment appointment);
}
