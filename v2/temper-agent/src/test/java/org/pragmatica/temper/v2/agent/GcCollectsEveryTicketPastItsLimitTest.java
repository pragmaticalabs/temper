package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;

/// #258 (C-V2-TICKET-SCAN, -2): `tickets/` is age-bounded whatever the ack state. Today `GcPlan.own` (GcPlan.java:22) plans nothing for a ticket with no acknowledgement, and `GcTickets.acknowledgedAt` reads
/// "acknowledged" only when NONE of `AckHandler.DELETE_ORDER`'s files is in the ticket directory, so a ticket holding any of them is never collected: one test per such state, each through the production wiring
/// exactly as production schedules the collection (`AgentMain.java:236` builds `GcWorker`; `HostExtras.collected`, HostExtras.java:110, hands it from `PollLoop.applyAnswer` on every poll answer).
/// Each ticket is the production seal of one ticket (`SealFixture`) with files taken away to make the state, aged THIRTY days (past any limit the ruling can name: the seven-day `GcPlan.TICKET_LIFE` or less);
/// its `ws/<id>` and `out/<id>` are asserted gone with it. These tests are RED until the collector bounds every state.
class GcCollectsEveryTicketPastItsLimitTest {
    private static final Duration PAST = Duration.ofDays(30);
    private static final int SECONDS = 15;
    private static final TicketId TEMPLATE = SealFixture.TICKET;
    private static final String ENDED = UnitShowFixture.ended("success", "exited", 0);
    private static final List<String> TEXTS = List.of(BookPaths.ACCEPT, BookPaths.GRANT, BookPaths.UNIT, BookPaths.SEALED);
    private static final String ID = "t10000000001";
    private static final String CLEANED = "t10000000002";
    private static final String UNSTORED = "t10000000003";

    /// The production seal of one ticket: the directory a sealed ticket holds (`accept.json`, `grant.json`, `unit.json`, the archive parts, `record.json`, `record.durable`).
    private static Path sealed(Path root, Path templateState) throws Exception {
        var host = SealFixture.of(Files.createTempDirectory(root, "host"), ENDED);
        var wiring = new ProductionWiringFixture(templateState, host.runner(), host.root());
        var sealing = wiring.loopSending(WiredFixture.quiet(Files.createTempDirectory(root, "quiet")), new ArrayList<>(), Collections.nCopies(3, ProductionWiringFixture.running(List.of(TEMPLATE))));

        wiring.started(TEMPLATE, host.windows().baseline().unwrap());
        sealing.pollOnce().unwrap();
        assertThat(wiring.has(TEMPLATE, BookPaths.DURABLE)).as("the template ticket is sealed by the production seal").isTrue();
        return wiring.ticket(TEMPLATE);
    }

    /// `tickets/<id>` made of the template's files `kept` (rewritten for `id`), plus `extra` empty marks, every entry and the directory aged `age`; with a `ws/<id>` and an `out/<id>` beside it.
    private static Scene scene(Path template, ProductionWiringFixture wiring, String id, Duration age, Set<String> kept, String... extra) throws IOException {
        var dir = Files.createDirectories(wiring.state().resolve("tickets").resolve(id));

        try (Stream<Path> files = Files.list(template)) {
            for (var file : files.filter(file -> kept.contains(file.getFileName().toString())).toList()) {
                copied(file, dir, id);
            }
        }
        for (var mark : extra) {
            Files.writeString(dir.resolve(mark), "");
        }
        aged(dir, age);
        var ws = Files.createDirectories(wiring.state().resolve("ws").resolve(id).resolve("target"));
        var out = Files.createDirectories(wiring.state().resolve("out").resolve(id).resolve("runs").resolve("1"));

        Files.writeString(ws.resolve("f"), "x");
        Files.writeString(out.resolve("exit"), "0\n");
        return new Scene(dir, ws.getParent(), out.getParent().getParent());
    }

    private static void copied(Path file, Path dir, String id) throws IOException {
        var name = file.getFileName().toString();

        if (TEXTS.contains(name)) {
            Files.writeString(dir.resolve(name), Files.readString(file, StandardCharsets.UTF_8).replace(TEMPLATE.value(), id), StandardCharsets.UTF_8);
        } else {
            Files.copy(file, dir.resolve(name));
        }
    }

    private static void aged(Path directory, Duration age) throws IOException {
        try (Stream<Path> files = Files.list(directory)) {
            for (var file : files.toList()) {
                Files.setLastModifiedTime(file, FileTime.from(Instant.now().minus(age)));
            }
        }
        Files.setLastModifiedTime(directory, FileTime.from(Instant.now().minus(age)));
    }

    private static boolean gone(Path path) {
        return !Files.exists(path, LinkOption.NOFOLLOW_LINKS);
    }

    private record Scene(Path ticket, Path workspace, Path out) {
        boolean collected() {
            return gone(ticket) && gone(workspace) && gone(out);
        }

        String left() {
            return "ticket dir " + (gone(ticket) ? "gone" : "STILL THERE") + ", ws " + (gone(workspace) ? "gone" : "STILL THERE") + ", out " + (gone(out) ? "gone" : "STILL THERE");
        }
    }

    /// The state `kept` (the template's files kept), `extra` marks added, aged thirty days: polled through the production wiring until collected or `SECONDS` pass.
    private static void assertCollected(Path root, Path state, Path quiet, Set<String> kept, List<TicketId> acks, String... extra) throws Exception {
        try (var path = new StartPathFixture(root)) {
            var wiring = path.wiring(state);
            var template = sealed(root, Files.createTempDirectory(root, "template"));
            var scene = scene(template, wiring, ID, PAST, kept, extra);
            var replies = new ArrayList<>(List.of(ProductionWiringFixture.stating(List.of(), acks, Option.none(), Option.none(), List.of())));

            replies.addAll(Collections.nCopies(600, ProductionWiringFixture.running(List.of())));
            var loop = wiring.loopSending(WiredFixture.quiet(quiet), new ArrayList<>(), replies);

            StartPathFixture.pollsUntil(loop, scene::collected, SECONDS);
            assertThat(scene.collected()).as("a ticket thirty days old, past any limit, is collected: " + scene.left()).isTrue();
        }
    }

    private static final Set<String> SEALED = Set.of(BookPaths.ACCEPT, BookPaths.GRANT, BookPaths.UNIT, UploadPaths.ARCHIVE, UploadPaths.LOG_TAIL, UploadPaths.REPORTS, BookPaths.SEALED, BookPaths.DURABLE);

    /// S8, the FIRST FAILING INPUT (CTO): sealed, durable, uploaded, never acked.
    @Test
    void aSealedDurableUploadedTicketThatIsNeverAckedIsCollected(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        assertCollected(root, state, quiet, SEALED, List.of(), UploadPaths.UPLOADED);
    }

    /// S6: sealed and durable, the upload never succeeds (the production fixture's controller answers `409` to every record `PUT`).
    @Test
    void aSealedDurableTicketThatIsNeverUploadedIsCollected(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        assertCollected(root, state, quiet, SEALED, List.of());
    }

    /// S7: the controller acks a ticket this host never uploaded; `AckHandler.acknowledged` ignores it (nothing deleted), so the ack changes nothing.
    @Test
    void aTicketAckedButNeverUploadedIsCollected(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        assertCollected(root, state, quiet, SEALED, List.of(TicketId.fromWire(ID)));
    }

    /// S5: `record.json` without `record.durable`: not yet sealed.
    @Test
    void aTicketWhoseRecordIsNotDurableIsCollected(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        assertCollected(root, state, quiet, Set.of(BookPaths.ACCEPT, BookPaths.GRANT, BookPaths.UNIT, UploadPaths.ARCHIVE, UploadPaths.LOG_TAIL, UploadPaths.REPORTS, BookPaths.SEALED), List.of());
    }

    /// S4: a seal begun and interrupted: archive parts, no `record.json`.
    @Test
    void aTicketWhoseSealWasInterruptedIsCollected(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        assertCollected(root, state, quiet, Set.of(BookPaths.ACCEPT, BookPaths.UNIT, UploadPaths.ARCHIVE, UploadPaths.LOG_TAIL, UploadPaths.REPORTS), List.of());
    }

    /// S3: started (`accept.json`, `grant.json`) and never sealed.
    @Test
    void aTicketStartedAndNeverSealedIsCollected(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        assertCollected(root, state, quiet, Set.of(BookPaths.ACCEPT, BookPaths.GRANT, BookPaths.UNIT), List.of());
    }

    /// S2: accepted and never started.
    @Test
    void aTicketAcceptedAndNeverStartedIsCollected(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        assertCollected(root, state, quiet, Set.of(BookPaths.ACCEPT), List.of());
    }

    /// S11: `out/<id>` with neither `tickets/<id>` nor `ws/<id>`: `GcTickets.orphans` reads only `ws/`, so nothing dates it.
    @Test
    void anOutDirectoryWithNeitherTicketNorWorkspaceIsCollected(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        try (var path = new StartPathFixture(root)) {
            var wiring = path.wiring(state);
            var out = Files.createDirectories(wiring.state().resolve("out").resolve(ID).resolve("runs").resolve("1"));

            Files.writeString(out.resolve("exit"), "0\n");
            Files.setLastModifiedTime(out, FileTime.from(Instant.now().minus(PAST)));
            Files.setLastModifiedTime(out.getParent(), FileTime.from(Instant.now().minus(PAST)));
            Files.setLastModifiedTime(out.getParent().getParent(), FileTime.from(Instant.now().minus(PAST)));
            var loop = wiring.loopSending(WiredFixture.quiet(quiet), new ArrayList<>(), Collections.nCopies(600, ProductionWiringFixture.running(List.of())));
            var root3 = out.getParent().getParent();

            StartPathFixture.pollsUntil(loop, () -> gone(root3), SECONDS);
            assertThat(gone(root3)).as("out/<id> of a ticket with no ticket directory and no workspace, thirty days old, is collected").isTrue();
        }
    }

    /// CONTROL, green today and to stay green: a ticket whose ack cleanup finished thirty days ago is collected (proves the collector runs in this wiring), and an unsettled ticket one day old is not.
    @Test
    void controlTheCleanedOldTicketGoesAndTheUnsettledYoungOneStays(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        try (var path = new StartPathFixture(root)) {
            var wiring = path.wiring(state);
            var template = sealed(root, Files.createTempDirectory(root, "template"));
            var cleaned = scene(template, wiring, CLEANED, PAST, Set.of(BookPaths.UNIT));
            var young = scene(template, wiring, ID, Duration.ofDays(1), SEALED, UploadPaths.UPLOADED);
            var loop = wiring.loopSending(WiredFixture.quiet(quiet), new ArrayList<>(), Collections.nCopies(600, ProductionWiringFixture.running(List.of())));

            StartPathFixture.pollsUntil(loop, cleaned::collected, SECONDS);
            assertThat(cleaned.collected()).as("the collector ran: " + cleaned.left()).isTrue();
            assertThat(young.left()).as("a young unsettled ticket is kept").isEqualTo("ticket dir STILL THERE, ws STILL THERE, out STILL THERE");
        }
    }

    private static List<String> steps(ProductionWiringFixture wiring, String id) {
        return wiring.alarms.stream().filter(alarm -> alarm.ticket().map(t -> t.value().equals(id)).or(false)).map(alarm -> alarm.step()).filter(step -> step.equals("upload-overdue") || step.equals("result-lost")).toList();
    }

    /// (b), the FAILING INPUT of C-V2-GC-LIMITS: an upload that always fails (the production fixture's controller answers `409` to every record `PUT`) leaves a sealed record that is the only copy of the result. Two hours after
    /// the seal the agent raises `upload-overdue` (T_upload is one hour) and the ticket stays; thirty days after, the SECOND and distinct alarm `result-lost` is raised and the ticket goes, each alarm once. The alarms reach the
    /// poll's alarm sink as `upload` does (`UploadWorker.raised`, `Failures.record`).
    @Test
    void anUploadThatAlwaysFailsAlarmsOverdueThenLostInOrderAndIsCollectedOnlyAtTheLimit(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        try (var path = new StartPathFixture(root)) {
            var wiring = path.wiring(state);
            var template = sealed(root, Files.createTempDirectory(root, "template"));
            var scene = scene(template, wiring, ID, Duration.ofHours(2), SEALED);
            var loop = wiring.loopSending(WiredFixture.quiet(quiet), new ArrayList<>(), Collections.nCopies(600, ProductionWiringFixture.running(List.of())));

            assertThat(StartPathFixture.pollsUntil(loop, () -> steps(wiring, ID).contains("upload-overdue"), SECONDS)).as("upload-overdue two hours after the seal").isTrue();
            for (var i = 0; i < 20; i++) {
                loop.pollOnce().unwrap();
                Thread.sleep(20);
            }
            assertThat(scene.left()).as("not collected before L_gc").isEqualTo("ticket dir STILL THERE, ws STILL THERE, out STILL THERE");
            assertThat(steps(wiring, ID)).as("result-lost is not raised before the collection").containsExactly("upload-overdue");

            aged(scene.ticket(), PAST);
            StartPathFixture.pollsUntil(loop, () -> scene.collected() && steps(wiring, ID).contains("result-lost"), SECONDS);

            assertThat(scene.collected()).as("collected at the limit: " + scene.left()).isTrue();
            assertThat(steps(wiring, ID)).as("both alarms, in order, each once").containsExactly("upload-overdue", "result-lost");
        }
    }

    /// An offer stored by the controller (S8) leaves the controller the record: its collection raises no alarm. The alarm channel is observed, not assumed: a second ticket, sealed and never stored, is collected in the SAME
    /// collection and raises `result-lost` (the collection's alarms reach the sink together), so the assertion of the first one's silence runs after the sink was proved to have been fed. Before this the assertion held
    /// also when no alarm could arrive at all (the collection is read on a later poll than the one that saw the directory gone).
    @Test
    void aStoredButNeverAckedTicketIsCollectedWithoutAnAlarm(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        try (var path = new StartPathFixture(root)) {
            var wiring = path.wiring(state);
            var template = sealed(root, Files.createTempDirectory(root, "template"));
            var stored = scene(template, wiring, ID, PAST, SEALED, UploadPaths.UPLOADED);
            var unstored = scene(template, wiring, UNSTORED, PAST, SEALED);
            var loop = wiring.loopSending(WiredFixture.quiet(quiet), new ArrayList<>(), Collections.nCopies(600, ProductionWiringFixture.running(List.of())));

            StartPathFixture.pollsUntil(loop, () -> stored.collected() && unstored.collected() && steps(wiring, UNSTORED).contains("result-lost"), SECONDS);

            assertThat(stored.collected()).isTrue();
            assertThat(steps(wiring, UNSTORED)).as("the alarm channel delivered this collection's alarms").contains("result-lost");
            assertThat(steps(wiring, ID)).as("the stored ticket raised no alarm").isEmpty();
        }
    }
}
