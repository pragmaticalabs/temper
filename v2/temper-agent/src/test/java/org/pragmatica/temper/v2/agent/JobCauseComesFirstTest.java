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
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;

/// Invariant (CTO 2026-12-12, the second window-read defect, smoke goca8v06ibwm): a record's `cause` names the job's own outcome first (its rc, its missing toolchain); a window fact that cannot be read because the
/// unit's cgroup is gone follows it, marked as the window's, and never replaces it and never fails the seal. The one site that orders them is `RecordBuilder.record`; the seal absorbs the failed read once, in `Sealer.read`.
/// Here the unit's cgroup directory is collected BEFORE the seal reads it (`SealFixture.ownGone`).
class JobCauseComesFirstTest {
    private static final TicketId ID = SealFixture.TICKET;
    private static final String FAILED_RC6 = UnitShowFixture.shown("failed", "failed", "exit-code", "exited", 6);
    private static final String FAILED_RC7 = UnitShowFixture.shown("failed", "failed", "exit-code", "exited", 7);

    private static TicketRecord sealedWithTheCgroupGone(Path root, Path state, String shown, String missing) throws Exception {
        var host = SealFixture.of(root, shown).ownGone();
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root(), Option.none());
        var out = wiring.ticket(ID).getParent().getParent().resolve("out").resolve(ID.value());

        Files.createDirectories(out);
        if (missing != null) {
            Files.writeString(out.resolve("toolchain-missing"), missing);
        }
        wiring.started(ID, host.windows().baseline().unwrap());

        var loop = wiring.loopReplying(ProductionWiringFixture.running(List.of(ID)));

        for (int poll = 0; poll < 4 && !wiring.has(ID, BookPaths.DURABLE); poll++) {
            loop.pollOnce();
        }
        assertThat(wiring.has(ID, BookPaths.DURABLE)).as("the seal succeeds with the window unreadable: record.durable within 4 polls").isTrue();

        return BookStores.MAPPER.readString(Files.readString(wiring.ticket(ID).resolve(BookPaths.SEALED), StandardCharsets.UTF_8), TicketRecord.class).unwrap();
    }

    @Test
    void aFailedBuildsCauseNamesItsRcBeforeTheUnreadableWindow(@TempDir Path root, @TempDir Path state) throws Exception {
        var record = sealedWithTheCgroupGone(root, state, FAILED_RC6, null);

        assertThat(record.exit()).isEqualTo(Exit.Exited.exited(6));
        assertThat(record.window()).as("the window is marked unreadable, not none").isEqualTo(WindowKills.UNREADABLE);
        assertThat(record.cause().or("")).startsWith("job exited rc 6; window unreadable: ").contains("memory.events");
        assertThat(VerdictRules.verdict(record).unwrap()).isInstanceOf(Verdict.Failed.class);
    }

    @Test
    void aMissingToolchainsCauseStaysFirstWhenTheWindowIsUnreadable(@TempDir Path root, @TempDir Path state) throws Exception {
        var record = sealedWithTheCgroupGone(root, state, FAILED_RC7, "mvn\n");

        assertThat(record.window()).isEqualTo(WindowKills.UNREADABLE);
        assertThat(record.cause().or("")).startsWith("toolchain-missing: mvn; window unreadable: ").contains("memory.events");
    }
}
