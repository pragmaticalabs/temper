package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;

/// #404: a job whose Maven exited 0 over a reported `BUILD FAILURE` (`job.sh` exit 9, `<out>/maven-reported-failure`) seals `FAILED(rc)`, never `PASSED`, with the sentence job.sh wrote as the record's cause, read by
/// the production findings seam (`ReportFindings`). The counts stay as parsed (0/0 here).
class MavenReportedFailureSealsFailedTest {
    private static final TicketId ID = SealFixture.TICKET;
    private static final String SAID = "Maven reported BUILD FAILURE with exit 0 (--fail-never or --fail-at-end); FAILURE modules: app-tests, terra-example-app-tests";
    private static final String FAILED_RC9 = UnitShowFixture.shown("failed", "failed", "exit-code", "exited", 9);

    private static TicketRecord sealed(Path root, Path state, String shown, String text) throws Exception {
        var host = SealFixture.of(root, shown);
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root(), Option.none());
        var out = wiring.ticket(ID).getParent().getParent().resolve("out").resolve(ID.value());

        Files.createDirectories(out);
        Files.writeString(out.resolve("maven-reported-failure"), text + "\n");
        Files.writeString(out.resolve("own-memory.events"), SealedRealRun.QUIET_COPY);
        wiring.started(ID, host.windows().baseline().unwrap());

        var loop = wiring.loopReplying(ProductionWiringFixture.running(List.of(ID)));

        for (int poll = 0; poll < 4 && !wiring.has(ID, BookPaths.DURABLE); poll++) {
            loop.pollOnce();
        }
        assertThat(wiring.has(ID, BookPaths.DURABLE)).as("record.durable within 4 polls").isTrue();

        return BookStores.MAPPER.readString(Files.readString(wiring.ticket(ID).resolve(BookPaths.SEALED), StandardCharsets.UTF_8), TicketRecord.class).unwrap();
    }

    @Test
    void exit9SealsFailedNotPassedAndNamesWhatMavenReported(@TempDir Path root, @TempDir Path state) throws Exception {
        var record = sealed(root, state, FAILED_RC9, SAID);

        assertThat(record.exit()).isEqualTo(Exit.Exited.exited(9));
        assertThat(record.counts().testcases()).as("counts stay as parsed").isZero();
        assertThat(record.cause()).isEqualTo(Option.some(SAID));
        assertThat(VerdictRules.verdict(record).unwrap()).isInstanceOf(Verdict.Failed.class);
    }

    @Test
    void exit6CarriesTheFailureModulesJobShNamed(@TempDir Path root, @TempDir Path state) throws Exception {
        var said = "Maven exited non-zero; FAILURE modules: app-tests, terra-example-app-tests";
        var record = sealed(root, state, UnitShowFixture.shown("failed", "failed", "exit-code", "exited", 6), said);

        assertThat(record.exit()).isEqualTo(Exit.Exited.exited(6));
        assertThat(record.cause()).isEqualTo(Option.some(said));
        assertThat(VerdictRules.verdict(record).unwrap()).isInstanceOf(Verdict.Failed.class);
    }
}
