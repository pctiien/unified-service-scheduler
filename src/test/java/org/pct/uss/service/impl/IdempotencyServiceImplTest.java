package org.pct.uss.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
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
import org.pct.uss.service.IdempotencyOperationExecutor;
import org.pct.uss.service.IdempotentCommand;
import org.pct.uss.service.dto.IdempotencyLookup;
import org.springframework.dao.DataIntegrityViolationException;

@ExtendWith(MockitoExtension.class)
class IdempotencyServiceImplTest {

    private static final String KEY = "key-1";
    private static final String HASH = "hash-1";
    private static final TestCommand COMMAND = new TestCommand(KEY);
    private static final TestCommand NO_KEY_COMMAND = new TestCommand(null);
    private static final TestCommand BLANK_KEY_COMMAND = new TestCommand("   ");
    private static final TestCommand OVERLONG_KEY_COMMAND = new TestCommand("a".repeat(65));

    @Mock
    private IdempotencyOperationExecutor operationExecutor;

    @Mock
    private IdempotencyHandler<TestCommand, String> handler;

    @InjectMocks
    private IdempotencyServiceImpl service;

    @Test
    void givenNullIdempotencyKey_whenExecute_thenDelegatesToTransactionWithoutLookup() {
        // given
        TestCommand command = NO_KEY_COMMAND;
        when(operationExecutor.execute(command, handler)).thenReturn("result");

        // when
        String result = service.execute(command, handler);

        // then
        assertThat(result).isEqualTo("result");
        verify(operationExecutor).execute(command, handler);
        verify(operationExecutor, never()).find(command, handler);
        verifyNoInteractions(handler);
    }

    @Test
    void givenNewIdempotencyKey_whenExecute_thenLooksUpThenExecutesTransaction() {
        // given
        TestCommand command = COMMAND;
        when(handler.requestHash(command)).thenReturn(HASH);
        when(operationExecutor.find(command, handler)).thenReturn(Optional.empty());
        when(operationExecutor.execute(command, HASH, handler)).thenReturn("result");

        // when
        String result = service.execute(command, handler);

        // then
        assertThat(result).isEqualTo("result");
        verify(handler).requestHash(command);
        verify(operationExecutor).find(command, handler);
        verify(operationExecutor).execute(command, HASH, handler);
    }

    @Test
    void givenExistingKeyWithMatchingHash_whenExecute_thenReplaysStoredResult() {
        // given
        TestCommand command = COMMAND;
        when(handler.requestHash(command)).thenReturn(HASH);
        when(operationExecutor.find(command, handler))
                .thenReturn(Optional.of(new IdempotencyLookup<>(HASH, "stored")));

        // when
        String result = service.execute(command, handler);

        // then
        assertThat(result).isEqualTo("stored");
        verify(handler).onReplay(command);
        verify(operationExecutor, never()).execute(command, HASH, handler);
    }

    @Test
    void givenExistingKeyWithDifferentHash_whenExecute_thenThrowsConflict() {
        // given
        TestCommand command = COMMAND;
        when(handler.requestHash(command)).thenReturn(HASH);
        when(operationExecutor.find(command, handler))
                .thenReturn(Optional.of(new IdempotencyLookup<>("other", "stored")));

        // when
        Throwable thrown = catchThrowable(() -> service.execute(command, handler));

        // then
        assertThat(thrown)
                .isInstanceOf(IdempotencyConflictException.class)
                .hasMessage("Idempotency key was already used with a different request payload");
        verify(operationExecutor, never()).execute(command, HASH, handler);
    }

    @Test
    void givenDuplicateKey_whenExecute_thenReplaysStoredWinner() {
        // given
        TestCommand command = COMMAND;
        when(handler.requestHash(command)).thenReturn(HASH);
        when(operationExecutor.find(command, handler))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(new IdempotencyLookup<>(HASH, "winner")));
        when(operationExecutor.execute(command, HASH, handler))
                .thenThrow(new DataIntegrityViolationException("duplicate"));

        // when
        String result = service.execute(command, handler);

        // then
        assertThat(result).isEqualTo("winner");
        verify(handler).onReplay(command);
        verify(operationExecutor, times(2)).find(command, handler);
    }

    @Test
    void givenDuplicateKeyWithDifferentWinnerHash_whenExecute_thenThrowsConflict() {
        // given
        TestCommand command = COMMAND;
        when(handler.requestHash(command)).thenReturn(HASH);
        when(operationExecutor.find(command, handler))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(new IdempotencyLookup<>("other", "winner")));
        when(operationExecutor.execute(command, HASH, handler))
                .thenThrow(new DataIntegrityViolationException("duplicate"));

        // when
        Throwable thrown = catchThrowable(() -> service.execute(command, handler));

        // then
        assertThat(thrown).isInstanceOf(IdempotencyConflictException.class);
        verify(operationExecutor, times(2)).find(command, handler);
    }

    @Test
    void givenDuplicateKeyWithoutStoredWinner_whenExecute_thenRethrowsDuplicateException() {
        // given
        TestCommand command = COMMAND;
        when(handler.requestHash(command)).thenReturn(HASH);
        when(operationExecutor.find(command, handler))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.empty());
        when(operationExecutor.execute(command, HASH, handler))
                .thenThrow(new DataIntegrityViolationException("duplicate"));

        // when
        Throwable thrown = catchThrowable(() -> service.execute(command, handler));

        // then
        assertThat(thrown)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessage("duplicate");
        verify(operationExecutor, times(2)).find(command, handler);
    }

    @Test
    void givenBlankIdempotencyKey_whenExecute_thenThrowsValidationException() {
        // given
        TestCommand command = BLANK_KEY_COMMAND;

        // when
        Throwable thrown = catchThrowable(() -> service.execute(command, handler));

        // then
        assertThat(thrown)
                .isInstanceOf(RequestValidationException.class)
                .hasMessage("Idempotency-Key must not be blank");
        verifyNoInteractions(operationExecutor, handler);
    }

    @Test
    void givenOverlongIdempotencyKey_whenExecute_thenThrowsValidationException() {
        // given
        TestCommand command = OVERLONG_KEY_COMMAND;

        // when
        Throwable thrown = catchThrowable(() -> service.execute(command, handler));

        // then
        assertThat(thrown)
                .isInstanceOf(RequestValidationException.class)
                .hasMessage("Idempotency-Key must be at most 64 characters");
        verifyNoInteractions(operationExecutor, handler);
    }

    private record TestCommand(String idempotencyKey) implements IdempotentCommand {
    }
}
