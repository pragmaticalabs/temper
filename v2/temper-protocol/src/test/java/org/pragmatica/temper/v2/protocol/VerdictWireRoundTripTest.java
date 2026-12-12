package org.pragmatica.temper.v2.protocol;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.verdict.FailureKind;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;

/// A verdict's wire text is the one reader's input and nothing else is: every verdict a writer can produce reads back as
/// itself, and a text no writer emits is refused. Kills the reader mutants that map a verdict name to another verdict.
class VerdictWireRoundTripTest {
    private static List<Verdict> everyVerdict() {
        var all = new ArrayList<Verdict>(List.of(Verdict.Cancelled.cancelled(),
                                                 Verdict.Expired.expired(),
                                                 Verdict.Empty.empty(),
                                                 Verdict.Passed.passed(),
                                                 Verdict.Running.running("agent-silent"),
                                                 Verdict.Running.running("tunnel-down"),
                                                 Verdict.Running.running(""),
                                                 Verdict.Overdue.overdue()));
        Stream.of(RefusalReason.values()).map(Verdict.Refused::refused).forEach(all::add);
        Stream.of(LostReason.values()).map(Verdict.Lost::lost).forEach(all::add);
        Stream.of(FailureKind.values()).map(Verdict.Failed::failed).forEach(all::add);
        return all;
    }

    @Test
    void everyVerdict_readsBackAsItself() {
        for (var verdict : everyVerdict()) {
            assertThat(Verdict.verdict(verdict.text()).unwrap()).as(verdict.text()).isEqualTo(verdict);
        }
    }

    @Test
    void distinctVerdicts_writeDistinctText() {
        assertThat(everyVerdict().stream().map(Verdict::text).distinct().count()).isEqualTo(everyVerdict().size());
    }

    /// L3: no writer emits an argument for a bare verdict, or a RUNNING without its cause marker.
    @ParameterizedTest
    @ValueSource(strings = {"PASSED(x)", "PASSED()", "CANCELLED(x)", "EMPTY()", "EXPIRED(x)", "RUNNING(x)", "RUNNING", "RUNNING()", "REFUSED", "LOST", "FAILED", "passed", "PASSED "})
    void aTextNoWriterEmits_isRefused(String text) {
        assertThat(Verdict.verdict(text).isFailure()).as(text).isTrue();
    }

    /// A cause with a newline writes text the reader cannot match: the writer's output must stay inside the reader's set.
    @Test
    void aRunningCauseWithANewline_neverWritesUnreadableText() {
        var attempt = Probe.factory(Verdict.Running.class, "running", "a\nb");

        if (attempt.outcome() == Probe.Outcome.BUILT) {
            var verdict = (Verdict) attempt.value();
            assertThat(Verdict.verdict(verdict.text()).unwrap()).isEqualTo(verdict);
        }
    }
}
