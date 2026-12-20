package org.pct.uss.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.pct.uss.service.IdempotencyHandler;
import org.pct.uss.service.IdempotentCommand;
import org.pct.uss.service.dto.IdempotencyLookup;

@ExtendWith(MockitoExtension.class)
class IdempotencyTransactionServiceImplTest {

    private static final String KEY = "key-1";
    private static final String HASH = "hash-1";
    private static final TestCommand COMMAND = new TestCommand(KEY);
    private static final TestCommand NO_KEY_COMMAND = new TestCommand(null);

    @Mock
    private IdempotencyHandler<TestCommand, String> handler;

    private final IdempotencyTransactionServiceImpl service =
            new IdempotencyTransactionServiceImpl();

    @Test
    void givenStoredLookup_whenFind_thenDelegatesToHandler() {
        // given
        IdempotencyLookup<String> lookup = new IdempotencyLookup<>(HASH, "stored");
        when(handler.find(COMMAND)).thenReturn(Optional.of(lookup));

        // when
        Optional<IdempotencyLookup<String>> result = service.find(COMMAND, handler);

        // then
        assertThat(result).contains(lookup);
        verify(handler).find(COMMAND);
        verifyNoMoreInteractions(handler);
    }

    @Test
    void givenCommand_whenExecuteWithoutKey_thenCallsPerformOnly() {
        // given
        TestCommand command = COMMAND;
        when(handler.perform(command)).thenReturn("result");

        // when
        String result = service.execute(command, handler);

        // then
        assertThat(result).isEqualTo("result");
        verify(handler).perform(command);
        verifyNoMoreInteractions(handler);
    }

    @Test
    void givenCommandWithNullKey_whenExecute_thenCallsPerformOnly() {
        // given
        TestCommand command = NO_KEY_COMMAND;
        when(handler.perform(command)).thenReturn("result");

        // when
        String result = service.execute(command, handler);

        // then
        assertThat(result).isEqualTo("result");
        verify(handler).perform(command);
        verifyNoMoreInteractions(handler);
    }

    @Test
    void givenKeyedCommand_whenExecute_thenReservesPerformsAndAttachesInOrder() {
        // given
        TestCommand command = COMMAND;
        when(handler.perform(command)).thenReturn("result");

        // when
        String result = service.execute(command, HASH, handler);

        // then
        assertThat(result).isEqualTo("result");
        InOrder order = inOrder(handler);
        order.verify(handler).reserve(command, HASH);
        order.verify(handler).perform(command);
        order.verify(handler).attach(command, "result");
    }

    private record TestCommand(String idempotencyKey) implements IdempotentCommand {
    }
}
