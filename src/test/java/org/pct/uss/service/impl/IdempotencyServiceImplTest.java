package org.pct.uss.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.pct.uss.exception.IdempotencyConflictException;
import org.pct.uss.exception.RequestValidationException;
import org.pct.uss.service.IdempotencyHandler;
import org.pct.uss.service.IdempotencyTransactionService;
import org.pct.uss.service.IdempotentCommand;
import org.pct.uss.service.dto.IdempotencyLookup;
import org.springframework.dao.DataIntegrityViolationException;

@ExtendWith(MockitoExtension.class)
class IdempotencyServiceImplTest {

    private static final String KEY = "key-1";
    private static final String HASH = "hash-1";
    private static final TestCommand COMMAND = new TestCommand();

    @Mock
    private IdempotencyTransactionService transactionService;

    @Mock
    private IdempotencyHandler<TestCommand, String> handler;

    @InjectMocks
    private IdempotencyServiceImpl service;

    @Test
    void nullKeyDelegatesToTransactionServiceWithoutLookup() {
        when(transactionService.execute(COMMAND, handler)).thenReturn("result");

        String result = service.execute(null, COMMAND, handler);

        assertThat(result).isEqualTo("result");
        verify(transactionService).execute(COMMAND, handler);
        verifyNoInteractions(handler);
    }

    @Test
    void newKeyLooksUpThenExecutesTransaction() {
        when(handler.requestHash(COMMAND)).thenReturn(HASH);
        when(transactionService.find(KEY, handler)).thenReturn(Optional.empty());
        when(transactionService.execute(KEY, HASH, COMMAND, handler)).thenReturn("result");

        String result = service.execute(KEY, COMMAND, handler);

        assertThat(result).isEqualTo("result");
        verify(handler).requestHash(COMMAND);
        verify(transactionService).find(KEY, handler);
        verify(transactionService).execute(KEY, HASH, COMMAND, handler);
    }

    @Test
    void existingKeyWithMatchingHashReplays() {
        when(handler.requestHash(COMMAND)).thenReturn(HASH);
        when(transactionService.find(KEY, handler))
                .thenReturn(Optional.of(new IdempotencyLookup<>(HASH, "stored")));

        String result = service.execute(KEY, COMMAND, handler);

        assertThat(result).isEqualTo("stored");
        verify(transactionService, never()).execute(KEY, HASH, COMMAND, handler);
    }

    @Test
    void existingKeyWithDifferentHashConflicts() {
        when(handler.requestHash(COMMAND)).thenReturn(HASH);
        when(transactionService.find(KEY, handler))
                .thenReturn(Optional.of(new IdempotencyLookup<>("other", "stored")));

        assertThatThrownBy(() -> service.execute(KEY, COMMAND, handler))
                .isInstanceOf(IdempotencyConflictException.class)
                .hasMessage("Idempotency key was already used with a different request payload");

        verify(transactionService, never()).execute(KEY, HASH, COMMAND, handler);
    }

    @Test
    void duplicateKeyReplaysTheStoredWinner() {
        when(handler.requestHash(COMMAND)).thenReturn(HASH);
        when(transactionService.find(KEY, handler))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(new IdempotencyLookup<>(HASH, "winner")));
        when(transactionService.execute(KEY, HASH, COMMAND, handler))
                .thenThrow(new DataIntegrityViolationException("duplicate"));

        String result = service.execute(KEY, COMMAND, handler);

        assertThat(result).isEqualTo("winner");
        verify(transactionService, times(2)).find(KEY, handler);
    }

    @Test
    void duplicateKeyWithDifferentWinnerHashConflicts() {
        when(handler.requestHash(COMMAND)).thenReturn(HASH);
        when(transactionService.find(KEY, handler))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(new IdempotencyLookup<>("other", "winner")));
        when(transactionService.execute(KEY, HASH, COMMAND, handler))
                .thenThrow(new DataIntegrityViolationException("duplicate"));

        assertThatThrownBy(() -> service.execute(KEY, COMMAND, handler))
                .isInstanceOf(IdempotencyConflictException.class);

        verify(transactionService, times(2)).find(KEY, handler);
    }

    @Test
    void duplicateKeyWithoutStoredWinnerIsRethrown() {
        when(handler.requestHash(COMMAND)).thenReturn(HASH);
        when(transactionService.find(KEY, handler))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.empty());
        when(transactionService.execute(KEY, HASH, COMMAND, handler))
                .thenThrow(new DataIntegrityViolationException("duplicate"));

        assertThatThrownBy(() -> service.execute(KEY, COMMAND, handler))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessage("duplicate");

        verify(transactionService, times(2)).find(KEY, handler);
    }

    @Test
    void blankKeyIsRejected() {
        assertThatThrownBy(() -> service.execute("   ", COMMAND, handler))
                .isInstanceOf(RequestValidationException.class)
                .hasMessage("Idempotency-Key must not be blank");

        verifyNoInteractions(transactionService, handler);
    }

    @Test
    void overlongKeyIsRejected() {
        assertThatThrownBy(() -> service.execute("a".repeat(65), COMMAND, handler))
                .isInstanceOf(RequestValidationException.class)
                .hasMessage("Idempotency-Key must be at most 64 characters");

        verifyNoInteractions(transactionService, handler);
    }

    private static final class TestCommand implements IdempotentCommand {
    }
}
