package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.AgentSeams;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.NetMode;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;

/// C-S4H-WIRING item 1-2, through the production wiring with the PRODUCTION findings seam (`AgentSeams.production()`): a unit that has ended seals the findings of the reports it left
/// in its own workspace `<state>/ws/<id>` (S4's tally), never `not produced`. A MUTATE spec is used so the manifest is not planned (no effective POM is asked of Maven): the counts and the
/// summary are what this pins. The unit's launch marker is in its out directory, a minute before the report was written (C-V213-R1).
class EndedUnitSealsItsReportsTest {
    private static final String ENDED = UnitShowFixture.ended("success", "exited", 0);

    private static Spec mutate() {
        return Spec.spec("pragmaticalabs/temper", StartPathFixture.HEAD, JobKind.MUTATE, List.of("compile"), List.of(), List.of(), Option.none(), 1, false, List.of("m1"), false, NetMode.HOST, Option.some(3600)).unwrap();
    }

    @Test
    void anEndedUnitSealsTheCountsOfTheReportsItLeft_notNotProduced(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws IOException {
        var host = SealFixture.of(root, ENDED);
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root(), AgentSeams.production().findings());
        var sent = new ArrayList<PollBody>();

        wiring.started(StartPathFixture.ID, host.windows().baseline().unwrap());
        java.nio.file.Files.writeString(wiring.ticket(StartPathFixture.ID).resolve(BookPaths.ACCEPT),
                                        BookStores.acceptText(AcceptRecord.acceptRecord(StartPathFixture.ID, 7, ProductionWiringFixture.B).withSpec(mutate())).unwrap());
        var out = wiring.state().resolve("out").resolve(StartPathFixture.ID.value());

        ReportFixture.text(out.resolve("runs").resolve("1").resolve("exit"), "0\n");
        ReportFixture.text(out.resolve("marker"), Instant.now().minus(Duration.ofMinutes(1)).getEpochSecond() + "000000000\n");
        ReportFixture.report(wiring.state().resolve("ws").resolve(StartPathFixture.ID.value()), "m", "surefire", "ATest", 3,
                             ReportFixture.ok("ATest", "first"), ReportFixture.ok("ATest", "second"), ReportFixture.failure("ATest", "third", "boom"));
        var loop = wiring.loopSending(WiredFixture.quiet(hostRoot), sent, ProductionWiringFixture.running(List.of(StartPathFixture.ID)), ProductionWiringFixture.running(List.of(StartPathFixture.ID)));

        loop.pollOnce().unwrap();
        var record = StartPathFixture.recordOf(wiring);

        assertThat(record.findingsAbsent().map(absent -> absent.reason()).or("")).as("the findings are read").isEmpty();
        assertThat(record.counts().surefire().testcases()).as("testcases of the report").isEqualTo(3);
        assertThat(record.counts().surefire().failed()).as("failed testcases").isEqualTo(1);
        assertThat(StartPathFixture.verdictOf(record)).as("a run with a failing test").startsWith("FAILED");
    }
}
