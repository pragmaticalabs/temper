package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;

import static org.assertj.core.api.Assertions.assertThat;

/// C-S4H-GC-POM-2, through the production wiring (`AgentMain`, nothing re-assembled): the agent collects by ticket lifetime, from the poll. A ticket is acknowledged when NONE of `AckHandler.DELETE_ORDER`'s files is in its
/// directory (the ack cleanup finished), dated by the directory: its `ws/<id>` goes six hours after, its `tickets/<id>` seven days after, the workspace first. A stored record that has not been acked (the `uploaded` mark is
/// one of those files, with its archive: without it the next poll finishes the cleanup the ack began and acknowledges the ticket then) or with any book file is collected at the same age (#258, C-V2-GC-LIMITS: no state keeps a ticket for ever, `GcCollectsEveryTicketPastItsLimitTest` holds one test per state); a young ticket loses nothing; a symlinked `ws/<id>` is unlinked and its target is never followed; an orphan `ws/<id>` (no `tickets/<id>`: the ticket directory is
/// always written first, `DiskTicketCreation.create`) is dated by itself. The mirror is no target.
class GcByTicketLifetimeRunsFromTheAgentTest {
    private static final int SECONDS = 15;

    private static void aged(Path path, Duration age) throws IOException {
        Files.setLastModifiedTime(path, FileTime.from(Instant.now().minus(age)));
    }

    /// `tickets/<id>` of a ticket whose ack cleanup finished: an empty directory (a leftover `unit.json` is no book file), aged.
    private static Path cleaned(ProductionWiringFixture wiring, String id, Duration age) throws IOException {
        var ticket = Files.createDirectories(wiring.state().resolve("tickets").resolve(id));

        Files.writeString(ticket.resolve("unit.json"), "x");
        aged(ticket.resolve("unit.json"), age);
        aged(ticket, age);
        return ticket;
    }

    /// `tickets/<id>` that still holds `file`, aged: a ticket the ack has not cleaned.
    private static Path holding(ProductionWiringFixture wiring, String id, String file, Duration age) throws IOException {
        var ticket = cleaned(wiring, id, age);

        Files.writeString(ticket.resolve(file), "x");
        aged(ticket.resolve(file), age);
        aged(ticket, age);
        return ticket;
    }

    private static Path workspace(ProductionWiringFixture wiring, String id) throws IOException {
        var ws = Files.createDirectories(wiring.state().resolve("ws").resolve(id).resolve("target"));

        Files.writeString(ws.resolve("f"), "x");
        return ws.getParent();
    }

    /// `out/<id>` of a ticket: the unit's out directory, with something in it.
    private static Path out(ProductionWiringFixture wiring, String id) throws IOException {
        var out = Files.createDirectories(wiring.state().resolve("out").resolve(id).resolve("runs").resolve("1"));

        Files.writeString(out.resolve("exit"), "0\n");
        return out.getParent().getParent();
    }

    private static boolean gone(Path path) {
        return !Files.exists(path, LinkOption.NOFOLLOW_LINKS);
    }

    @Test
    void gcByTicketLifetime_runsFromTheAgent(@TempDir Path root, @TempDir Path state, @TempDir Path quiet, @TempDir Path elsewhere) throws Exception {
        try (var path = new StartPathFixture(root)) {
            var wiring = path.wiring(state);
            var old = cleaned(wiring, "t10000000001", Duration.ofDays(30));
            var oldWs = workspace(wiring, "t10000000001");
            var oldOut = out(wiring, "t10000000001");
            var day = cleaned(wiring, "t10000000002", Duration.ofDays(1));
            var dayWs = workspace(wiring, "t10000000002");
            var dayOut = out(wiring, "t10000000002");
            var young = cleaned(wiring, "t10000000003", Duration.ofMinutes(1));
            var youngWs = workspace(wiring, "t10000000003");
            var youngOut = out(wiring, "t10000000003");
            var stored = holding(wiring, "t10000000004", UploadPaths.UPLOADED, Duration.ofDays(30));
            Files.writeString(stored.resolve(UploadPaths.ARCHIVE), "x");
            aged(stored.resolve(UploadPaths.ARCHIVE), Duration.ofDays(30));
            aged(stored, Duration.ofDays(30));
            var resumed = holding(wiring, "t10000000010", UploadPaths.UPLOADED, Duration.ofDays(30));
            var storedWs = workspace(wiring, "t10000000004");
            var storedOut = out(wiring, "t10000000004");
            var archived = holding(wiring, "t10000000005", UploadPaths.ARCHIVE, Duration.ofDays(30));
            var archivedWs = workspace(wiring, "t10000000005");
            var youngStored = holding(wiring, "t10000000009", UploadPaths.UPLOADED, Duration.ofDays(1));
            Files.writeString(youngStored.resolve(UploadPaths.ARCHIVE), "x");
            aged(youngStored.resolve(UploadPaths.ARCHIVE), Duration.ofDays(1));
            aged(youngStored, Duration.ofDays(1));
            var youngStoredWs = workspace(wiring, "t10000000009");
            var linked = cleaned(wiring, "t10000000006", Duration.ofDays(30));
            Files.writeString(elsewhere.resolve("precious"), "x");
            var link = Files.createSymbolicLink(Files.createDirectories(wiring.state().resolve("ws")).resolve("t10000000006"), elsewhere);
            var orphanWs = workspace(wiring, "t10000000007");
            aged(orphanWs, Duration.ofDays(2));
            var orphanOut = out(wiring, "t10000000007");
            var youngOrphanWs = workspace(wiring, "t10000000008");
            var mirror = Files.createDirectories(wiring.state().resolve("mirror").resolve("pragmaticalabs").resolve("temper.git"));
            var loop = wiring.loopSending(WiredFixture.quiet(quiet), new ArrayList<>(), Collections.nCopies(600, ProductionWiringFixture.running(List.of())));

            var collected = StartPathFixture.pollsUntil(loop, () -> gone(old) && gone(oldWs) && gone(dayWs) && gone(link) && gone(linked) && gone(orphanWs) && gone(stored) && gone(archived), SECONDS);

            assertThat(collected).as("the agent collected the tickets past their lifetime").isTrue();
            assertThat(gone(oldOut)).as("out/<id> goes with its ticket, before its workspace").isTrue();
            assertThat(gone(dayOut)).as("out/<id> goes with the workspace, six hours after the cleanup").isTrue();
            assertThat(gone(orphanOut)).as("out/<id> of an orphan workspace goes with it").isTrue();
            assertThat(Files.exists(youngOut)).as("a young ticket's out directory").isTrue();
            assertThat(gone(storedOut)).as("a stored record never acked loses its out directory at the ticket's life").isTrue();
            assertThat(Files.exists(day)).as("one day after the cleanup the ticket directory stays (seven days)").isTrue();
            assertThat(Files.exists(young)).as("a young ticket's directory").isTrue();
            assertThat(Files.exists(youngWs)).as("a young ticket's workspace").isTrue();
            assertThat(Files.exists(youngOrphanWs)).as("a young orphan workspace").isTrue();
            assertThat(gone(stored)).as("a stored record whose ack never came is collected at the ticket's life, not kept however old").isTrue();
            assertThat(gone(storedWs)).as("and its workspace").isTrue();
            assertThat(gone(archived)).as("a ticket still holding its archive is collected at the ticket's life").isTrue();
            assertThat(gone(archivedWs)).as("and its workspace").isTrue();
            assertThat(Files.exists(resumed)).as("a stored record with no archive is a cleanup the ack began: the poll finishes it (AckHandler.resumed), so the ticket is acknowledged now and kept seven days").isTrue();
            assertThat(Files.exists(youngStored)).as("a young stored record is kept").isTrue();
            assertThat(Files.exists(youngStoredWs)).as("and its workspace").isTrue();
            assertThat(Files.exists(elsewhere.resolve("precious"))).as("a symlinked workspace is unlinked, its target never followed").isTrue();
            assertThat(Files.exists(mirror)).as("the mirror is no ticket's target").isTrue();
        }
    }
}
