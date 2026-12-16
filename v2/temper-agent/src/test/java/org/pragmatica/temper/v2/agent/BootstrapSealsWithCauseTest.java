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
import org.pragmatica.temper.v2.protocol.verdict.CauseTable;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;

/// #379: a job whose bootstrap pre-step failed (`job.sh` exit 8, the main run never started) seals FAILED with the named cause `bootstrap` in `TicketRecord.cause`, read from the exit by the production findings seam
/// (`ReportFindings`), so `temper result` and `temper wait` say `bootstrap` and not only rc 8. The verdict never reads the cause: exit 8 stays `FAILED(rc)`. Any other exit carries no such cause.
class BootstrapSealsWithCauseTest {
    private static final TicketId ID = SealFixture.TICKET;
    private static final String FAILED_RC8 = UnitShowFixture.shown("failed", "failed", "exit-code", "exited", 8);
    private static final String FAILED_RC6 = UnitShowFixture.shown("failed", "failed", "exit-code", "exited", 6);

    private static TicketRecord sealed(Path root, Path state, String shown) throws Exception {
        return sealed(root, state, shown, true);
    }

    private static TicketRecord sealed(Path root, Path state, String shown, boolean ownMemoryCopy) throws Exception {
        var host = SealFixture.of(root, shown);
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root(), Option.none());
        var out = wiring.ticket(ID).getParent().getParent().resolve("out").resolve(ID.value());

        Files.createDirectories(out);
        Files.writeString(out.resolve("bootstrap-exit"), "1\n");
        if (ownMemoryCopy) {
            Files.writeString(out.resolve("own-memory.events"), SealedRealRun.QUIET_COPY);
        }
        wiring.started(ID, host.windows().baseline().unwrap());

        var loop = wiring.loopReplying(ProductionWiringFixture.running(List.of(ID)));

        for (int poll = 0; poll < 4 && !wiring.has(ID, BookPaths.DURABLE); poll++) {
            loop.pollOnce();
        }
        assertThat(wiring.has(ID, BookPaths.DURABLE)).as("record.durable within 4 polls").isTrue();

        return BookStores.MAPPER.readString(Files.readString(wiring.ticket(ID).resolve(BookPaths.SEALED), StandardCharsets.UTF_8), TicketRecord.class).unwrap();
    }

    @Test
    void exit8SealsFailedWithTheCauseBootstrap(@TempDir Path root, @TempDir Path state) throws Exception {
        var record = sealed(root, state, FAILED_RC8);

        assertThat(record.exit()).isEqualTo(Exit.Exited.exited(8));
        assertThat(record.cause()).isEqualTo(Option.some("bootstrap"));
        assertThat(VerdictRules.verdict(record).unwrap()).as("the verdict never reads the cause").isInstanceOf(Verdict.Failed.class);
        assertThat(CauseTable.cause(record, VerdictRules.verdict(record).unwrap())).as("`temper show` names the cause: bootstrap, not product").isEqualTo(TicketCause.BOOTSTRAP);
    }

    @Test
    void exit8WithTheOwnMemoryCopyAbsentNamesBootstrapFirstThenTheWindowAndStillYieldsBootstrap(@TempDir Path root, @TempDir Path state) throws Exception {
        var record = sealed(root, state, FAILED_RC8, false);

        assertThat(record.cause().or("")).startsWith("bootstrap; window unreadable");
        assertThat(CauseTable.cause(record, VerdictRules.verdict(record).unwrap())).isEqualTo(TicketCause.BOOTSTRAP);
    }

    @Test
    void anotherExitCarriesNoBootstrapCause(@TempDir Path root, @TempDir Path state) throws Exception {
        assertThat(sealed(root, state, FAILED_RC6).cause().or("")).doesNotContain("bootstrap");
    }

    @Test
    void anotherExitIsStillProduct(@TempDir Path root, @TempDir Path state) throws Exception {
        var record = sealed(root, state, FAILED_RC6);

        assertThat(CauseTable.cause(record, VerdictRules.verdict(record).unwrap())).isEqualTo(TicketCause.PRODUCT);
    }
}
