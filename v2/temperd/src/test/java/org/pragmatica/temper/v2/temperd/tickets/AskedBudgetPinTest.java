package org.pragmatica.temper.v2.temperd.tickets;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.Fleet;
import org.pragmatica.temper.v2.controller.ReadClock;
import org.pragmatica.temper.v2.controller.Submission;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.assertj.core.api.Assertions.assertThat;

/// The submit books a spec with no `--mem` at the same default the re-book of temper#576 takes for what it asked.
class AskedBudgetPinTest {
    private static final UtcInstant NOW = UtcInstant.fromWire("2026-12-03T10:00:00Z");

    @Test
    void theSubmitsDefaultIsTheAskedDefault() {
        var exec = RawSpec.rawSpec("pragmaticalabs/temper", TemperdHarness.SHA, "exec", List.of("compile"), List.of(), List.of(),
                                   Option.none(), 1, false, List.of(), false, "host", Option.none());

        assertBooksTheDefaultOf(JobKind.BUILD, SubmitTestBase.raw(Option.none(), 1, false));
        assertBooksTheDefaultOf(JobKind.EXEC, exec);
    }

    private static void assertBooksTheDefaultOf(JobKind kind, RawSpec raw) {
        var submission = Tickets.SubmitCommand.submitCommand("lane-a", raw, "source", Option.none(), Option.none())
                                              .submission(0, ReadClock.readClock(NOW, NOW), Fleet.fleet(List.of()))
                                              .unwrap();

        assertThat(submission.budget()).isEqualTo(Submission.defaultBudget(kind)).isEqualTo(submission.asked());
    }
}
