package org.pct.uss.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.pct.uss.domain.AppointmentStatus;
import org.pct.uss.exception.AppointmentConflictException;
import org.pct.uss.exception.IdempotencyConflictException;
import org.pct.uss.service.IdempotencyService;
import org.pct.uss.service.dto.BookingCommand;
import org.pct.uss.service.dto.BookingResult;

@ExtendWith(MockitoExtension.class)
class BookingIdempotencyServiceTest {

    private static final String KEY = "key-1";
    private static final BookingCommand COMMAND = new BookingCommand(
            1L, 2L, 1L, OffsetDateTime.parse("2026-12-21T10:20:00+07:00"));
    private static final BookingResult RESULT = new BookingResult(
            99L, 5L, 1L, 1L, 2L, 10L, 20L,
            LocalDateTime.of(2026, 12, 21, 3, 20),
            LocalDateTime.of(2026, 12, 21, 4, 50),
            AppointmentStatus.CONFIRMED);

    @Mock
    private IdempotencyService idempotencyService;

    @Mock
    private BookingIdempotencyHandler bookingIdempotencyHandler;

    @InjectMocks
    private BookingIdempotencyService service;

    @Test
    void bookDelegatesToIdempotencyServiceWithBookingHandler() {
        when(idempotencyService.execute(KEY, COMMAND, bookingIdempotencyHandler))
                .thenReturn(RESULT);

        BookingResult result = service.book(COMMAND, KEY);

        assertThat(result).isSameAs(RESULT);
        verify(idempotencyService).execute(KEY, COMMAND, bookingIdempotencyHandler);
    }

    @Test
    void bookTranslatesIdempotencyConflictToAppointmentConflict() {
        when(idempotencyService.execute(KEY, COMMAND, bookingIdempotencyHandler))
                .thenThrow(new IdempotencyConflictException("key conflict"));

        assertThatThrownBy(() -> service.book(COMMAND, KEY))
                .isInstanceOf(AppointmentConflictException.class)
                .hasMessage("key conflict");
    }
}
