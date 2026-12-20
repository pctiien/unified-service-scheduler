package org.pct.uss.domain.rule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

class TimeIntervalTest {

    private static final LocalDateTime TEN = LocalDateTime.of(2026, 12, 21, 10, 0);

    @Test
    void givenStartAndDuration_whenCreateInterval_thenComputesEnd() {
        // given
        int durationMinutes = 90;

        // when
        TimeInterval interval = TimeInterval.of(TEN, durationMinutes);

        // then
        assertThat(interval.start()).isEqualTo(TEN);
        assertThat(interval.end()).isEqualTo(TEN.plusMinutes(90));
    }

    @Test
    void givenTouchingIntervals_whenCheckOverlap_thenDoesNotOverlap() {
        // given
        TimeInterval first = TimeInterval.of(TEN, 60);
        TimeInterval second = TimeInterval.of(TEN.plusMinutes(60), 30);

        // when
        boolean firstOverlapsSecond = first.overlaps(second);
        boolean secondOverlapsFirst = second.overlaps(first);

        // then
        assertThat(firstOverlapsSecond).isFalse();
        assertThat(secondOverlapsFirst).isFalse();
    }

    @Test
    void givenPartiallyOverlappingIntervals_whenCheckOverlap_thenOverlaps() {
        // given
        TimeInterval first = TimeInterval.of(TEN, 60);
        TimeInterval second = TimeInterval.of(TEN.plusMinutes(30), 60);

        // when
        boolean firstOverlapsSecond = first.overlaps(second);
        boolean secondOverlapsFirst = second.overlaps(first);

        // then
        assertThat(firstOverlapsSecond).isTrue();
        assertThat(secondOverlapsFirst).isTrue();
    }

    @Test
    void givenArbitraryMinuteStart_whenCreateInterval_thenPreservesStartAndComputesEnd() {
        // given
        LocalDateTime start = TEN.plusMinutes(20);
        int durationMinutes = 45;

        // when
        TimeInterval interval = TimeInterval.of(start, durationMinutes);

        // then
        assertThat(interval.start()).isEqualTo(TEN.plusMinutes(20));
        assertThat(interval.end()).isEqualTo(TEN.plusMinutes(65));
    }

    @Test
    void givenNonPositiveDuration_whenCreateInterval_thenThrowsIllegalArgumentException() {
        // given
        int durationMinutes = 0;

        // when
        Throwable thrown = catchThrowable(() -> TimeInterval.of(TEN, durationMinutes));

        // then
        assertThat(thrown).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void givenEndNotAfterStart_whenCreateInterval_thenThrowsIllegalArgumentException() {
        // given
        LocalDateTime start = TEN;
        LocalDateTime end = TEN;

        // when
        Throwable thrown = catchThrowable(() -> new TimeInterval(start, end));

        // then
        assertThat(thrown).isInstanceOf(IllegalArgumentException.class);
    }
}
