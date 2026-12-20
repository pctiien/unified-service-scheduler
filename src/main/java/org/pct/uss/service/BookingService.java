package org.pct.uss.service;

import org.pct.uss.service.dto.BookingCommand;
import org.pct.uss.service.dto.BookingResult;

public interface BookingService {

    BookingResult book(BookingCommand command, String idempotencyKey);
}
