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
    private static final TestCommand COMMAND = new TestCommand();

    @Mock
    private IdempotencyHandler<TestCommand, String> handler;

    private final IdempotencyTransactionServiceImpl service =
            new IdempotencyTransactionServiceImpl();

    @Test
    void findDelegatesToHandler() {
        IdempotencyLookup<String> lookup = new IdempotencyLookup<>(HASH, "stored");
        when(handler.find(KEY)).thenReturn(Optional.of(lookup));

        Optional<IdempotencyLookup<String>> result = service.find(KEY, handler);

        assertThat(result).contains(lookup);
        verify(handler).find(KEY);
        verifyNoMoreInteractions(handler);
    }

    @Test
    void executeWithoutKeyCallsPerformOnly() {
        when(handler.perform(COMMAND)).thenReturn("result");

        String result = service.execute(COMMAND, handler);

        assertThat(result).isEqualTo("result");
        verify(handler).perform(COMMAND);
        verifyNoMoreInteractions(handler);
    }

    @Test
    void executeWithKeyReservesPerformsAndAttachesInOrder() {
        when(handler.perform(COMMAND)).thenReturn("result");

        String result = service.execute(KEY, HASH, COMMAND, handler);

        assertThat(result).isEqualTo("result");
        InOrder order = inOrder(handler);
        order.verify(handler).reserve(KEY, HASH);
        order.verify(handler).perform(COMMAND);
        order.verify(handler).attach(KEY, "result");
    }

    private static final class TestCommand implements IdempotentCommand {
    }
}
