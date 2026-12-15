package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.book.BookPaths;

import static org.assertj.core.api.Assertions.assertThat;

/// #364 F4 (ii): a `grant.json` written by an agent of the older shape (no `beside`) does not parse. The ticket's ended unit is sealed ONCE with the cause in its record (an `unreadable` window, the record's `cause`), and no
/// poll alarms on it: the failure is absorbed at the seal (FER), not repeated per poll. Without it the sweep alarmed the ticket on every poll and never sealed it.
class UnparseableGrantSealsOnceTest {
    private static final String ENDED = UnitShowFixture.ended("success", "exited", 0);

    private static ProductionWiringFixture oldShape(Path root, Path state) throws IOException {
        var host = SealFixture.of(root, ENDED);
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root());
        var grant = wiring.ticket(SealFixture.TICKET).resolve(BookPaths.GRANT);

        wiring.started(SealFixture.TICKET, host.windows().baseline().unwrap());
        Files.writeString(grant, Files.readString(grant).replace("\"beside\"", "\"besides\""));
        return wiring;
    }

    @Test
    void anEndedUnitWhoseGrantDoesNotParseIsSealedOnceWithTheCauseAndNoAlarm(@TempDir Path root, @TempDir Path state) throws IOException {
        var wiring = oldShape(root, state);
        var id = SealFixture.TICKET;
        var answer = ProductionWiringFixture.running(List.of(id));

        wiring.loopReplying(answer).pollOnce();
        var first = Files.readString(wiring.ticket(id).resolve(BookPaths.SEALED));
        wiring.loopReplying(answer).pollOnce();

        assertThat(wiring.has(id, BookPaths.DURABLE)).as("record.durable").isTrue();
        assertThat(first).as("the record names the cause").contains("grant.json does not parse").contains("unreadable").contains("beside");
        assertThat(Files.readString(wiring.ticket(id).resolve(BookPaths.SEALED))).as("sealed once: the second poll writes nothing").isEqualTo(first);
        assertThat(wiring.alarms).as("no alarm on any poll").isEmpty();
    }
}
