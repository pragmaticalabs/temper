package org.pragmatica.temper.v2.agent;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.agent.window.EventCounts;

import static org.assertj.core.api.Assertions.assertThat;

/// `memory.events` read by name: `oom` and `oom_kill`, any other key ignored, a missing key a failure (never zero).
class EventCountsTest {
    @Test
    void oomAndOomKillAreReadByNameAmongOtherKeys() {
        var text = "low 0\nhigh 0\nmax 4\noom 3\noom_kill 2\noom_group_kill 0\n";

        assertThat(EventCounts.eventCounts(text).unwrap()).isEqualTo(EventCounts.counts(2, 3));
    }

    @Test
    void aMissingKeyIsAFailure() {
        assertThat(EventCounts.eventCounts("oom 3\n").isFailure()).isTrue();
        assertThat(EventCounts.eventCounts("oom_kill 3\n").isFailure()).isTrue();
    }

    @Test
    void aLineThatIsNotAKeyAndANumberIsAFailure() {
        assertThat(EventCounts.eventCounts("oom x\noom_kill 1\n").isFailure()).isTrue();
        assertThat(EventCounts.eventCounts("oom 1 2\noom_kill 1\n").isFailure()).isTrue();
    }

    @Test
    void sumAddsBothCountersAndTheEmptySumIsZero() {
        assertThat(EventCounts.sum(List.of(EventCounts.counts(1, 2), EventCounts.counts(3, 4)))).isEqualTo(EventCounts.counts(4, 6));
        assertThat(EventCounts.sum(List.of())).isEqualTo(EventCounts.counts(0, 0));
    }
}
