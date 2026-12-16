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

/// #330 with #331's record-cause field: a job that ended at `job.sh`'s toolchain preflight (exit 7, `<out>/toolchain-missing` naming the commands) seals terminal with the named cause
/// `toolchain-missing: <commands>` in `TicketRecord.cause`, read from the out directory by the production findings seam (`ReportFindings`); any other exit carries no such cause. The verdict never reads the
/// cause: exit 7 stays `FAILED(rc)`, so `VERDICT_RULES_VERSION` does not move.
class ToolchainMissingSealsWithCauseTest {
    private static final TicketId ID = SealFixture.TICKET;
    private static final String FAILED_RC7 = UnitShowFixture.shown("failed", "failed", "exit-code", "exited", 7);
    private static final String FAILED_RC5 = UnitShowFixture.shown("failed", "failed", "exit-code", "exited", 5);

    private static TicketRecord sealed(Path root, Path state, String shown, String missing) throws Exception {
        var host = SealFixture.of(root, shown);
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root(), Option.none());
        var out = wiring.ticket(ID).getParent().getParent().resolve("out").resolve(ID.value());

        Files.createDirectories(out);
        Files.writeString(out.resolve("own-memory.events"), SealedRealRun.QUIET_COPY);
        if (missing != null) {
            Files.writeString(out.resolve("toolchain-missing"), missing);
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
    void exit7SealsTerminalWithTheCauseNamingTheMissingCommands(@TempDir Path root, @TempDir Path state) throws Exception {
        var record = sealed(root, state, FAILED_RC7, "mvn\njava\n");

        assertThat(record.exit()).isEqualTo(Exit.Exited.exited(7));
        assertThat(record.cause()).isEqualTo(Option.some("toolchain-missing: mvn java"));
        assertThat(VerdictRules.verdict(record).unwrap()).as("the verdict never reads the cause").isInstanceOf(Verdict.Failed.class);
    }

    @Test
    void exit7WithoutTheFileStillNamesTheCause(@TempDir Path root, @TempDir Path state) throws Exception {
        assertThat(sealed(root, state, FAILED_RC7, null).cause()).isEqualTo(Option.some("toolchain-missing"));
    }

    @Test
    void anotherExitCarriesNoToolchainCauseEvenWithTheFilePresent(@TempDir Path root, @TempDir Path state) throws Exception {
        assertThat(sealed(root, state, FAILED_RC5, "mvn\n").cause().or("")).doesNotContain("toolchain-missing");
    }
}
