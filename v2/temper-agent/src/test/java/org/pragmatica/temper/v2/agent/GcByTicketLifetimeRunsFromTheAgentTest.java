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

/// C-S4H-GC-POM item 1, through the production wiring (`AgentMain`, `AgentSeams.production()`'s collector, nothing re-assembled): the agent collects by ticket lifetime, from the poll. A ticket whose record is stored
/// (`uploaded`, UploadPaths.UPLOADED) loses `ws/<id>` six hours after the mark and `tickets/<id>` seven days after it; a ticket whose ack cleanup finished (`AckHandler` removed every book file: an empty directory) is dated by its directory;
/// a ticket that is not acked, and a ticket that is young, lose nothing; a symlinked `ws/<id>` is unlinked and its target is never followed. The bundle and the mirror are no target.
class GcByTicketLifetimeRunsFromTheAgentTest {
    private static final int SECONDS = 15;

    private static void aged(Path path, Duration age) throws IOException {
        Files.setLastModifiedTime(path, FileTime.from(Instant.now().minus(age)));
    }

    /// `tickets/<id>` of a ticket whose record the controller stored and whose ack has not come: the archive and the `uploaded` mark, aged.
    private static Path stored(ProductionWiringFixture wiring, String id, Duration age) throws IOException {
        var ticket = Files.createDirectories(wiring.state().resolve("tickets").resolve(id));

        for (var file : List.of(UploadPaths.ARCHIVE, UploadPaths.UPLOADED)) {
            Files.writeString(ticket.resolve(file), "x");
            aged(ticket.resolve(file), age);
        }
        aged(ticket, age);
        return ticket;
    }

    private static Path workspace(ProductionWiringFixture wiring, String id) throws IOException {
        var ws = Files.createDirectories(wiring.state().resolve("ws").resolve(id).resolve("target"));

        Files.writeString(ws.resolve("f"), "x");
        return ws.getParent();
    }

    private static boolean gone(Path path) {
        return !Files.exists(path, LinkOption.NOFOLLOW_LINKS);
    }

    @Test
    void gcByTicketLifetime_runsFromTheAgent(@TempDir Path root, @TempDir Path state, @TempDir Path quiet, @TempDir Path elsewhere) throws Exception {
        try (var path = new StartPathFixture(root)) {
            var wiring = path.wiring(state);
            var old = stored(wiring, "t10000000001", Duration.ofDays(30));
            var oldWs = workspace(wiring, "t10000000001");
            var day = stored(wiring, "t10000000002", Duration.ofDays(1));
            var dayWs = workspace(wiring, "t10000000002");
            var young = stored(wiring, "t10000000003", Duration.ofMinutes(1));
            var youngWs = workspace(wiring, "t10000000003");
            var unacked = stored(wiring, "t10000000004", Duration.ofDays(30));
            Files.delete(unacked.resolve(UploadPaths.UPLOADED));
            var unackedWs = workspace(wiring, "t10000000004");
            var cleaned = Files.createDirectories(wiring.state().resolve("tickets").resolve("t10000000005"));
            aged(cleaned, Duration.ofDays(30));
            var cleanedWs = workspace(wiring, "t10000000005");
            var linked = stored(wiring, "t10000000006", Duration.ofDays(30));
            Files.writeString(elsewhere.resolve("precious"), "x");
            var link = Files.createSymbolicLink(Files.createDirectories(wiring.state().resolve("ws")).resolve("t10000000006"), elsewhere);
            var mirror = Files.createDirectories(wiring.state().resolve("mirror").resolve("pragmaticalabs").resolve("temper.git"));
            var loop = wiring.loopSending(WiredFixture.quiet(quiet), new ArrayList<>(), Collections.nCopies(600, ProductionWiringFixture.running(List.of())));

            var collected = StartPathFixture.pollsUntil(loop, () -> gone(old) && gone(oldWs) && gone(dayWs) && gone(cleaned) && gone(cleanedWs) && gone(link) && gone(linked), SECONDS);

            assertThat(collected).as("the agent collected the tickets past their lifetime").isTrue();
            assertThat(Files.exists(day)).as("one day after the mark the ticket directory stays (seven days)").isTrue();
            assertThat(Files.exists(young)).as("a young ticket's directory").isTrue();
            assertThat(Files.exists(youngWs)).as("a young ticket's workspace").isTrue();
            assertThat(Files.exists(unacked)).as("a ticket that is not acked keeps its directory however old").isTrue();
            assertThat(Files.exists(unackedWs)).as("and its workspace").isTrue();
            assertThat(Files.exists(elsewhere.resolve("precious"))).as("a symlinked workspace is unlinked, its target never followed").isTrue();
            assertThat(Files.exists(mirror)).as("the mirror is no ticket's target").isTrue();
        }
    }
}
