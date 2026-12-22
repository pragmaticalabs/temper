package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.book.BookPaths;

import static org.assertj.core.api.Assertions.assertThat;

/// #516 item 1: a ticket whose `grant.json` does not parse (an older agent's shape) and that has no unit identity (revoked or never started) has nothing to seal against. It is treated as a ticket with no grant:
/// left to the controller's backstop, and the sweep raises no `seal-failed` on any poll (zlviyukwwynn raised it 466 times).
class UnparseableGrantWithoutUnitSettlesTest {
    @Test
    void anUnparseableGrantWithNoUnitRaisesNoSealAlarmOnAnyPoll(@TempDir Path root, @TempDir Path state) throws IOException {
        var host = SealFixture.of(root, UnitShowFixture.ended("success", "exited", 0));
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root());
        var id = SealFixture.TICKET;
        var grant = wiring.ticket(id).resolve(BookPaths.GRANT);

        wiring.running(id);
        Files.writeString(grant, Files.readString(grant).replace("\"beside\"", "\"besides\""));
        var answer = ProductionWiringFixture.running(List.of(id));
        wiring.loopReplying(answer).pollOnce();
        wiring.loopReplying(answer).pollOnce();

        assertThat(wiring.alarms.stream().filter(alarm -> alarm.step().equals("seal")).toList()).as("no seal alarm on any poll").isEmpty();
    }
}
