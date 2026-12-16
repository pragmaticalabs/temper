package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.unit.UnitSettle;
import org.pragmatica.temper.v2.agent.window.OwnSnapshot;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;

/// #360: a job that ended at `job.sh`'s refusal (exit 3, `<out>/refused` naming the reason) seals terminal with the reason as the named cause in `TicketRecord.cause` (the record is what `temper result` and
/// `temper wait` hand the user), so a tracked `.mvn/maven.config` that sets `maven.repo.local` reads `repo-local-in-config`, not only rc 3. A build that ended rc 3 and left no `refused` file, and any other exit, carry no
/// such cause. The verdict never reads the cause.
class RefusedSealsWithCauseTest {
    private static final TicketId ID = SealFixture.TICKET;
    private static final String FAILED_RC3 = UnitShowFixture.shown("failed", "failed", "exit-code", "exited", 3);
    private static final String FAILED_RC5 = UnitShowFixture.shown("failed", "failed", "exit-code", "exited", 5);

    /// The unit's main exit (`UnitShowFixture.shown`) plus the hang guard: the seal no longer waits for a copy that is not there.
    private static final Clock PAST_THE_BOUND = Clock.fixed(Instant.parse("2026-12-04T20:49:30Z").plus(Duration.ofSeconds(30).multipliedBy(UnitSettle.GUARD_FACTOR)), ZoneOffset.UTC);

    private static TicketRecord sealed(Path root, Path state, String shown, String refused) throws Exception {
        return sealed(root, state, shown, refused, true);
    }

    private static TicketRecord sealed(Path root, Path state, String shown, String refused, boolean copy) throws Exception {
        var host = SealFixture.of(root, shown);
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root(), Option.none(), PAST_THE_BOUND);
        var out = wiring.ticket(ID).getParent().getParent().resolve("out").resolve(ID.value());

        Files.createDirectories(out);
        // job.sh is the unit's main process, so its ExecStopPost copy of own memory.events exists after a refusal too (I-W1, #364).
        if (copy) {
            Files.writeString(out.resolve("own-memory.events"), SealedRealRun.QUIET_COPY);
        }
        if (refused != null) {
            Files.writeString(out.resolve("refused"), refused);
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
    void exit3SealsTerminalWithTheRefusalNamedInTheCause(@TempDir Path root, @TempDir Path state) throws Exception {
        var record = sealed(root, state, FAILED_RC3, "repo-local-in-config\n");

        assertThat(record.exit()).isEqualTo(Exit.Exited.exited(3));
        assertThat(record.cause()).isEqualTo(Option.some("repo-local-in-config"));
        assertThat(VerdictRules.verdict(record).unwrap()).as("the verdict never reads the cause").isInstanceOf(Verdict.Failed.class);
    }

    @Test
    void exit3WithoutTheRefusedFileHasNoRefusalCause(@TempDir Path root, @TempDir Path state) throws Exception {
        assertThat(sealed(root, state, FAILED_RC3, null).cause().or("")).doesNotContain("repo-local-in-config");
    }

    @Test
    void anotherExitCarriesNoRefusalCauseEvenWithTheFilePresent(@TempDir Path root, @TempDir Path state) throws Exception {
        assertThat(sealed(root, state, FAILED_RC5, "repo-local-in-config\n").cause().or("")).doesNotContain("repo-local-in-config");
    }

    /// The unit's ExecStopPost copy is absent although the unit reached its end state (`failed`; the named cause `OwnSnapshot.COPY_MISSING`, C-398): the seal still happens (FER, `Sealer.absorbed`), the exit stays rc 3, the refusal stays the first words of the cause and the window is named unreadable after it, never read as zero kills.
    @Test
    void exit3WithTheCopyAbsentAfterTheEndStateStillNamesTheRefusalAndTheWindowUnreadable(@TempDir Path root, @TempDir Path state) throws Exception {
        var record = sealed(root, state, FAILED_RC3, "repo-local-in-config\n", false);

        assertThat(record.exit()).isEqualTo(Exit.Exited.exited(3));
        assertThat(record.cause().or("")).startsWith("repo-local-in-config; window unreadable: ").contains(OwnSnapshot.COPY_MISSING);
        assertThat(VerdictRules.verdict(record).unwrap()).as("the verdict never reads the cause").isInstanceOf(Verdict.Failed.class);
    }
}
