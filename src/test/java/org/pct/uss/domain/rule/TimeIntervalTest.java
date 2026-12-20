package org.pct.uss.domain.rule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

class TimeIntervalTest {

    private static final LocalDateTime TEN = LocalDateTime.of(2026, 12, 21, 10, 0);

    @Test
    void computesEndFromDuration() {
        TimeInterval interval = TimeInterval.of(TEN, 90);

        assertThat(interval.start()).isEqualTo(TEN);
        assertThat(interval.end()).isEqualTo(TEN.plusMinutes(90));
    }

    @Test
    void touchingIntervalsDoNotOverlap() {
        TimeInterval first = TimeInterval.of(TEN, 60);
        TimeInterval second = TimeInterval.of(TEN.plusMinutes(60), 30);

        assertThat(first.overlaps(second)).isFalse();
        assertThat(second.overlaps(first)).isFalse();
    }

    @Test
    void partiallyOverlappingIntervalsDoOverlap() {
        TimeInterval first = TimeInterval.of(TEN, 60);
        TimeInterval second = TimeInterval.of(TEN.plusMinutes(30), 60);

        assertThat(first.overlaps(second)).isTrue();
        assertThat(second.overlaps(first)).isTrue();
    }

    @Test
    void arbitraryMinuteStartIsSupported() {
        TimeInterval interval = TimeInterval.of(TEN.plusMinutes(20), 45);

        assertThat(interval.start()).isEqualTo(TEN.plusMinutes(20));
        assertThat(interval.end()).isEqualTo(TEN.plusMinutes(65));
    }

    @Test
    void rejectsNonPositiveDuration() {
        assertThatThrownBy(() -> TimeInterval.of(TEN, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsEndNotAfterStart() {
        assertThatThrownBy(() -> new TimeInterval(TEN, TEN))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
