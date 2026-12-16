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

/// #406: a mutate unit that ended `REFUSED(preflight-undecided)` (exit 12) left the reason in `<out>/<id>/refused` (`MutateProcess`); the seal carries that line as `TicketRecord.cause`, read by the production findings
/// seam (`ReportFindings`). No file means no cause, and another exit never reads the file for this. The verdict never reads the cause, so `VERDICT_RULES_VERSION` does not move.
class MutateRefusalSealsWithCauseTest {
    private static final TicketId ID = SealFixture.TICKET;
    private static final String FAILED_RC12 = UnitShowFixture.shown("failed", "failed", "exit-code", "exited", 12);
    private static final String FAILED_RC5 = UnitShowFixture.shown("failed", "failed", "exit-code", "exited", 5);

    private static TicketRecord sealed(Path root, Path state, String shown, String missing) throws Exception {
        var host = SealFixture.of(root, shown);
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root(), Option.none());
        var out = wiring.ticket(ID).getParent().getParent().resolve("out").resolve(ID.value());

        Files.createDirectories(out);
        Files.writeString(out.resolve("own-memory.events"), SealedRealRun.QUIET_COPY);
        if (missing != null) {
            Files.writeString(out.resolve("refused"), missing);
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
    void exit12SealsTerminalWithTheReasonTheUnitLeft(@TempDir Path root, @TempDir Path state) throws Exception {
        var record = sealed(root, state, FAILED_RC12, "not definitions: MutantDef.oldText is null\n");

        assertThat(record.exit()).isEqualTo(Exit.Exited.exited(12));
        assertThat(record.cause()).isEqualTo(Option.some("not definitions: MutantDef.oldText is null"));
    }

    @Test
    void exit12WithoutTheFileCarriesNoCause(@TempDir Path root, @TempDir Path state) throws Exception {
        assertThat(sealed(root, state, FAILED_RC12, null).cause()).isEqualTo(Option.none());
    }

    @Test
    void anotherExitCarriesNoRefusalCauseEvenWithTheFilePresent(@TempDir Path root, @TempDir Path state) throws Exception {
        assertThat(sealed(root, state, FAILED_RC5, "absent: x\n").cause()).isEqualTo(Option.none());
    }
}
