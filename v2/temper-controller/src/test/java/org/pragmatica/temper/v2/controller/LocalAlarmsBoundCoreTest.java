package org.pragmatica.temper.v2.controller;

import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.controller.ControllerError.LocalAlarmsOutOfBound;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Partitions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.failureOf;

/// C-V228-R2: the core bounds an agent's `local_alarms[]` itself: at most 64 alarms of at most 200 characters. Breaking inputs: one
/// alarm over the count, one character over the width, and a hostile list of a million-character alarm; the bounds themselves are admitted.
class LocalAlarmsBoundCoreTest {
    private static PollBody pollOf(List<String> alarms) {
        return new PollBody(1, "v1", "terms", 10, 10, 0, 0, 0, Partitions.partitions(1, 1, 1),
                            List.of(), List.of(), List.of(), List.of(), List.of(), alarms);
    }

    private static List<String> alarms(int count, int width) {
        return Collections.nCopies(count, "a".repeat(width));
    }

    @Test
    void bounded_atBothBounds_isTheSamePoll() {
        var poll = pollOf(alarms(64, 200));

        assertThat(LocalAlarms.bounded(poll).unwrap()).isSameAs(poll);
    }

    @Test
    void bounded_noAlarms_isTheSamePoll() {
        var poll = pollOf(List.of());

        assertThat(LocalAlarms.bounded(poll).unwrap()).isSameAs(poll);
    }

    @Test
    void bounded_oneAlarmOverTheCount_isRefused_namingTheCount() {
        var cause = (LocalAlarmsOutOfBound) failureOf(LocalAlarms.bounded(pollOf(alarms(65, 1))));

        assertThat(cause.what()).isEqualTo("count");
        assertThat(cause.found()).isEqualTo(65);
        assertThat(cause.limit()).isEqualTo(64);
    }

    @Test
    void bounded_oneCharacterOverTheWidth_isRefused_namingTheWidest() {
        var cause = (LocalAlarmsOutOfBound) failureOf(LocalAlarms.bounded(pollOf(List.of("short", "a".repeat(201), "b".repeat(10)))));

        assertThat(cause.what()).isEqualTo("widest alarm in characters");
        assertThat(cause.found()).isEqualTo(201);
        assertThat(cause.limit()).isEqualTo(200);
    }

    @Test
    void bounded_aMillionCharacterAlarm_isRefused() {
        assertThat(failureOf(LocalAlarms.bounded(pollOf(List.of("a".repeat(1_000_000)))))).isInstanceOf(LocalAlarmsOutOfBound.class);
    }
}
