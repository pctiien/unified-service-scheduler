package org.pct.uss;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pct.uss.exception.AppointmentConflictException;
import org.pct.uss.repository.AppointmentRepository;
import org.pct.uss.repository.IdempotencyKeyRepository;
import org.pct.uss.service.BookingService;
import org.pct.uss.service.dto.BookingCommand;
import org.pct.uss.service.dto.BookingResult;
import org.pct.uss.support.AbstractIntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * True double-booking concurrency test: independent requests (no idempotency key)
 * race for the same technician/bay interval. The deterministic DB locks must let
 * exactly one request commit.
 */
class BookingConcurrencyIntegrationTest extends AbstractIntegrationTest {

    private static final int CONCURRENT_REQUESTS = 20;

    @Autowired
    BookingService bookingService;

    @Autowired
    AppointmentRepository appointmentRepository;

    @Autowired
    IdempotencyKeyRepository idempotencyKeyRepository;

    @BeforeEach
    void cleanBefore() {
        cleanDatabase();
    }

    @AfterEach
    void cleanAfter() {
        cleanDatabase();
    }

    @Test
    void concurrentDifferentRequestsForSameIntervalAllowExactlyOneBooking() throws Exception {
        BookingCommand command = new BookingCommand(
                1L, 2L, 1L,
                OffsetDateTime.parse("2027-02-01T10:20:00+07:00"),
                null
        );

        ExecutorService executor = Executors.newFixedThreadPool(CONCURRENT_REQUESTS);
        CountDownLatch ready = new CountDownLatch(CONCURRENT_REQUESTS);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<BookingResult>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < CONCURRENT_REQUESTS; i++) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                    return bookingService.book(command);
                }));
            }

            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            int successes = 0;
            int conflicts = 0;
            for (Future<BookingResult> future : futures) {
                try {
                    future.get(30, TimeUnit.SECONDS);
                    successes++;
                } catch (ExecutionException failure) {
                    if (failure.getCause() instanceof AppointmentConflictException) {
                        conflicts++;
                    } else {
                        throw failure;
                    }
                }
            }

            assertThat(successes).isEqualTo(1);
            assertThat(conflicts).isEqualTo(CONCURRENT_REQUESTS - 1);
            assertThat(appointmentRepository.count()).isEqualTo(1);
            assertThat(idempotencyKeyRepository.count()).isZero();
        } finally {
            executor.shutdownNow();
        }
    }

    private void cleanDatabase() {
        idempotencyKeyRepository.deleteAllInBatch();
        appointmentRepository.deleteAllInBatch();
    }
}
