package org.pct.uss.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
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
import org.pct.uss.exception.RequestValidationException;
import org.pct.uss.metrics.AppointmentMetrics;
import org.pct.uss.service.IdempotencyHandler;
import org.pct.uss.service.IdempotencyService;
import org.pct.uss.service.dto.BookingCommand;
import org.pct.uss.service.dto.BookingResult;

@ExtendWith(MockitoExtension.class)
class BookingServiceImplTest {

    private static final String KEY = "key-1";
    private static final BookingCommand COMMAND = new BookingCommand(
            1L, 2L, 1L, OffsetDateTime.parse("2026-12-21T10:20:00+07:00"), KEY);
    private static final BookingCommand NULL_KEY_COMMAND = new BookingCommand(
            1L, 2L, 1L, OffsetDateTime.parse("2026-12-21T10:20:00+07:00"), null);
    private static final BookingResult RESULT = new BookingResult(
            99L, 5L, 1L, 1L, 2L, 10L, 20L,
            LocalDateTime.of(2026, 12, 21, 3, 20),
            LocalDateTime.of(2026, 12, 21, 4, 50),
            AppointmentStatus.CONFIRMED);

    @Mock
    private IdempotencyService idempotencyService;

    @Mock
    private IdempotencyHandler<BookingCommand, BookingResult> bookingIdempotencyHandler;

    @Mock
    private AppointmentMetrics appointmentMetrics;

    @InjectMocks
    private BookingServiceImpl service;

    @Test
    void givenBookingCommand_whenBook_thenDelegatesToIdempotencyService() {
        // given
        when(idempotencyService.execute(COMMAND, bookingIdempotencyHandler))
                .thenReturn(RESULT);

        // when
        BookingResult result = service.book(COMMAND);

        // then
        assertThat(result).isSameAs(RESULT);
        verify(idempotencyService).execute(COMMAND, bookingIdempotencyHandler);
        verify(appointmentMetrics).recordBooking(eq("success"), anyLong());
    }

    @Test
    void givenNullIdempotencyKey_whenBook_thenDelegatesToIdempotencyService() {
        // given
        when(idempotencyService.execute(NULL_KEY_COMMAND, bookingIdempotencyHandler))
                .thenReturn(RESULT);

        // when
        BookingResult result = service.book(NULL_KEY_COMMAND);

        // then
        assertThat(result).isSameAs(RESULT);
        verify(idempotencyService).execute(NULL_KEY_COMMAND, bookingIdempotencyHandler);
        verify(appointmentMetrics).recordBooking(eq("success"), anyLong());
    }

    @Test
    void givenIdempotencyConflict_whenBook_thenThrowsAppointmentConflict() {
        // given
        when(idempotencyService.execute(COMMAND, bookingIdempotencyHandler))
                .thenThrow(new IdempotencyConflictException("key conflict"));

        // when
        Throwable thrown = catchThrowable(() -> service.book(COMMAND));

        // then
        assertThat(thrown)
                .isInstanceOf(AppointmentConflictException.class)
                .hasMessage("key conflict");
        verify(appointmentMetrics).recordBooking(eq("conflict"), anyLong());
    }

    @Test
    void givenValidationError_whenBook_thenRecordsValidationOutcome() {
        // given
        when(idempotencyService.execute(COMMAND, bookingIdempotencyHandler))
                .thenThrow(new RequestValidationException("invalid idempotency key"));

        // when
        Throwable thrown = catchThrowable(() -> service.book(COMMAND));

        // then
        assertThat(thrown)
                .isInstanceOf(RequestValidationException.class)
                .hasMessage("invalid idempotency key");
        verify(appointmentMetrics).recordBooking(eq("validation_error"), anyLong());
    }
}
