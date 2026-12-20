package org.pct.uss.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.pct.uss.domain.AppointmentStatus;
import org.pct.uss.exception.AppointmentConflictException;
import org.pct.uss.exception.RequestValidationException;
import org.pct.uss.service.BookingTransactionService;
import org.pct.uss.service.IdempotencyService;
import org.pct.uss.service.dto.BookingCommand;
import org.pct.uss.service.dto.BookingResult;
import org.pct.uss.service.dto.IdempotencyLookup;
import org.springframework.dao.DataIntegrityViolationException;

@ExtendWith(MockitoExtension.class)
class BookingServiceImplTest {

    private static final String KEY = "key-1";
    private static final String HASH = "hash-1";
    private static final BookingCommand COMMAND = new BookingCommand(
            1L, 2L, 1L, OffsetDateTime.parse("2026-12-21T10:20:00+07:00"));
    private static final BookingResult RESULT = new BookingResult(
            99L, 5L, 1L, 1L, 2L, 10L, 20L,
            LocalDateTime.of(2026, 12, 21, 3, 20),
            LocalDateTime.of(2026, 12, 21, 4, 50),
            AppointmentStatus.CONFIRMED);

    @Mock
    private BookingTransactionService bookingTransactionService;

    @Mock
    private IdempotencyService idempotencyService;

    @InjectMocks
    private BookingServiceImpl service;

    @Test
    void noKeyDelegatesToTransactionService() {
        when(bookingTransactionService.book(COMMAND, null, null)).thenReturn(RESULT);

        BookingResult result = service.book(COMMAND, null);

        assertThat(result).isSameAs(RESULT);
        verifyNoInteractions(idempotencyService);
    }

    @Test
    void newKeyHashesThenDelegatesToTransactionService() {
        when(idempotencyService.hash(COMMAND)).thenReturn(HASH);
        when(idempotencyService.find(KEY)).thenReturn(Optional.empty());
        when(bookingTransactionService.book(COMMAND, KEY, HASH)).thenReturn(RESULT);

        BookingResult result = service.book(COMMAND, KEY);

        assertThat(result).isSameAs(RESULT);
        verify(idempotencyService).hash(COMMAND);
        verify(bookingTransactionService).book(COMMAND, KEY, HASH);
    }

    @Test
    void existingKeyWithMatchingHashReplays() {
        when(idempotencyService.hash(COMMAND)).thenReturn(HASH);
        when(idempotencyService.find(KEY))
                .thenReturn(Optional.of(new IdempotencyLookup(HASH, RESULT)));

        BookingResult result = service.book(COMMAND, KEY);

        assertThat(result).isSameAs(RESULT);
        verifyNoInteractions(bookingTransactionService);
    }

    @Test
    void existingKeyWithDifferentHashConflicts() {
        when(idempotencyService.hash(COMMAND)).thenReturn(HASH);
        when(idempotencyService.find(KEY))
                .thenReturn(Optional.of(new IdempotencyLookup("other-hash", RESULT)));

        assertThatThrownBy(() -> service.book(COMMAND, KEY))
                .isInstanceOf(AppointmentConflictException.class)
                .hasMessage("Idempotency key was already used with a different request payload");

        verifyNoInteractions(bookingTransactionService);
    }

    @Test
    void duplicateKeyExceptionReplaysTheStoredResult() {
        when(idempotencyService.hash(COMMAND)).thenReturn(HASH);
        when(idempotencyService.find(KEY))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(new IdempotencyLookup(HASH, RESULT)));
        when(bookingTransactionService.book(COMMAND, KEY, HASH))
                .thenThrow(new DataIntegrityViolationException("duplicate key"));

        BookingResult result = service.book(COMMAND, KEY);

        assertThat(result).isSameAs(RESULT);
    }

    @Test
    void duplicateKeyExceptionWithDifferentStoredHashConflicts() {
        when(idempotencyService.hash(COMMAND)).thenReturn(HASH);
        when(idempotencyService.find(KEY))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(new IdempotencyLookup("other-hash", RESULT)));
        when(bookingTransactionService.book(COMMAND, KEY, HASH))
                .thenThrow(new DataIntegrityViolationException("duplicate key"));

        assertThatThrownBy(() -> service.book(COMMAND, KEY))
                .isInstanceOf(AppointmentConflictException.class)
                .hasMessage("Idempotency key was already used with a different request payload");
    }

    @Test
    void duplicateKeyExceptionWithoutStoredKeyIsRethrown() {
        when(idempotencyService.hash(COMMAND)).thenReturn(HASH);
        when(idempotencyService.find(KEY))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.empty());
        when(bookingTransactionService.book(COMMAND, KEY, HASH))
                .thenThrow(new DataIntegrityViolationException("duplicate key"));

        assertThatThrownBy(() -> service.book(COMMAND, KEY))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessage("duplicate key");
    }

    @Test
    void blankKeyIsRejected() {
        assertThatThrownBy(() -> service.book(COMMAND, "   "))
                .isInstanceOf(RequestValidationException.class)
                .hasMessage("Idempotency-Key must not be blank");

        verifyNoInteractions(idempotencyService, bookingTransactionService);
    }

    @Test
    void overlongKeyIsRejected() {
        assertThatThrownBy(() -> service.book(COMMAND, "a".repeat(65)))
                .isInstanceOf(RequestValidationException.class)
                .hasMessage("Idempotency-Key must be at most 64 characters");

        verifyNoInteractions(idempotencyService, bookingTransactionService);
    }
}
