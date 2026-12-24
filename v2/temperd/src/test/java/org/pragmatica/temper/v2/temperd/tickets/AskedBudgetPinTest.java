package org.pragmatica.temper.v2.temperd.tickets;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.controller.Submission;
import org.pragmatica.temper.v2.protocol.spec.JobKind;

import static org.assertj.core.api.Assertions.assertThat;


/// The submit books a spec with no `--mem` at the same default the re-book of temper#576 takes for what it asked.
class AskedBudgetPinTest {
    @Test
    void theSubmitsDefaultIsTheAskedDefault() {
        Stream.of(JobKind.values())
              .forEach(kind -> assertThat(Tickets.SubmitCommand.defaultBudget(kind)).as(kind.name()).isEqualTo(Submission.defaultBudget(kind)));
    }
}
