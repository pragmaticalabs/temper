package org.pragmatica.temper.v2.agent;

import org.pragmatica.temper.v2.agent.window.EventCounts;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// `memory.events` read by name: `oom` and `oom_kill`, any other key ignored, a missing key a failure (never zero).
class EventCountsTest {
    @Test
    void oomAndOomKillAreReadByNameAmongOtherKeys() {
        var text = "low 0\nhigh 0\nmax 4\noom 3\noom_kill 2\noom_group_kill 0\n";

        assertThat(EventCounts.eventCounts(text).unwrap()).isEqualTo(EventCounts.eventCounts(2, 3));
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
    void aTextCutShortIsUnreadableAndNamesTheFile() {
        var cut = EventCounts.eventCounts("oom 3\noom_kill 2");

        assertThat(cut.isFailure()).isTrue();
        assertThat(cut.fold(cause -> cause.message(), value -> "success")).startsWith("Cannot read memory.events");
    }

    @Test
    void plusAddsBothCounters() {
        assertThat(EventCounts.eventCounts(1, 2).plus(EventCounts.eventCounts(3, 4))).isEqualTo(EventCounts.eventCounts(4,
                                                                                                                        6));
    }
}
