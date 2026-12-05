package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;

import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.adapter.DiskRecordWriter;
import org.pragmatica.temper.v2.agent.book.RecordBytes;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.unit.UnitError;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Unit.unit;

/// IB4, D1155: `record.json` is written by fsync, then rename(tmp, record.json), once. The disk is real; the two steps that
/// cannot be seen from outside (the sync and the rename) are seams a test can order and fail.
class DiskRecordWriterTest {
    private static final byte[] FIRST = "{\"first\":1}".getBytes(StandardCharsets.UTF_8);
    private static final byte[] SECOND = "{\"second\":2}".getBytes(StandardCharsets.UTF_8);

    private static RecordBytes bytes(byte[] value) {
        return RecordBytes.recordBytes(value, "h");
    }

    private static Path ticket(Path dir) throws Exception {
        return Files.createDirectories(dir.resolve("t00000000001"));
    }

    @Test
    void theFileHoldsExactlyTheBytesItWasGivenAndNoSiblingIsLeft(@TempDir Path dir) throws Exception {
        var ticket = ticket(dir);

        DiskRecordWriter.diskRecordWriter(dir).write(SealFixture.TICKET, bytes(FIRST)).unwrap();

        assertThat(Files.readAllBytes(ticket.resolve("record.json"))).isEqualTo(FIRST);
        try (var files = Files.list(ticket)) {
            assertThat(files.map(path -> path.getFileName().toString()).sorted().toList()).containsExactly("record.durable", "record.json");
        }
    }

    @Test
    void aSecondWriteIsRefusedAndTheFirstRecordStaysIntact(@TempDir Path dir) throws Exception {
        var ticket = ticket(dir);
        var writer = DiskRecordWriter.diskRecordWriter(dir);
        writer.write(SealFixture.TICKET, bytes(FIRST)).unwrap();

        var again = writer.write(SealFixture.TICKET, bytes(SECOND));

        assertThat(again.isFailure()).isTrue();
        assertThat(Files.readAllBytes(ticket.resolve("record.json"))).isEqualTo(FIRST);
    }

    @Test
    void theSyncSeesTheWholeSiblingAndNoRecordYetAndRunsBeforeTheRename(@TempDir Path dir) throws Exception {
        var ticket = ticket(dir);
        var log = new ArrayList<String>();
        DiskRecordWriter.Sync sync = file -> synced(log, file, ticket);
        DiskRecordWriter.Publish publish = (from, to) -> published(log);

        DiskRecordWriter.diskRecordWriter(dir, sync, publish).write(SealFixture.TICKET, bytes(FIRST));

        assertThat(log).containsExactly("sync:" + new String(FIRST, StandardCharsets.UTF_8) + ":record-absent", "publish");
    }

    private static Result<Unit> synced(List<String> log, Path file, Path ticket) {
        return Result.lift(Causes::fromThrowable, (ThrowingFn0<String>) () -> Files.readString(file))
                     .map(text -> log.add("sync:" + text + ":" + presence(ticket)))
                     .map(added -> unit());
    }

    private static String presence(Path ticket) {
        return Files.isRegularFile(ticket.resolve("record.json"))
               ? "record-present"
               : "record-absent";
    }

    private static Result<Unit> published(List<String> log) {
        log.add("publish");
        return Result.success(unit());
    }

    @Test
    void aFailedSyncNeverPublishesAndLeavesNoRecord(@TempDir Path dir) throws Exception {
        var ticket = ticket(dir);
        var log = new ArrayList<String>();
        DiskRecordWriter.Sync sync = file -> HostError.Unreadable.unreadable(file.toString(), "no space").result();
        DiskRecordWriter.Publish publish = (from, to) -> published(log);

        var written = DiskRecordWriter.diskRecordWriter(dir, sync, publish).write(SealFixture.TICKET, bytes(FIRST));

        assertThat(written.isFailure()).isTrue();
        assertThat(log).isEmpty();
        assertThat(Files.isRegularFile(ticket.resolve("record.json"))).isFalse();
    }

    @Test
    void aFaultAfterTheSiblingBeforeTheRenameLeavesNoRecord(@TempDir Path dir) throws Exception {
        var ticket = ticket(dir);
        DiskRecordWriter.Sync sync = file -> Result.success(unit());
        DiskRecordWriter.Publish publish = (from, to) -> HostError.Unreadable.unreadable(to.toString(), "killed").result();

        var written = DiskRecordWriter.diskRecordWriter(dir, sync, publish).write(SealFixture.TICKET, bytes(FIRST));

        assertThat(written.isFailure()).isTrue();
        assertThat(Files.isRegularFile(ticket.resolve("record.json"))).isFalse();
    }

    // ---- the file system, not a check, makes the write once; the durable steps are seen through a fault-injecting channel

    private static List<String> names(Path ticket) throws Exception {
        try (var files = Files.list(ticket)) {
            return files.map(path -> path.getFileName().toString()).sorted().toList();
        }
    }

    /// A channel opener over the real files that keeps what was forced and closed, can fail a force, and can run something once the
    /// first channel is opened (a second writer arriving between the first one's check and its publish).
    private static final class Seen implements DiskRecordWriter.Opener {
        final List<String> events = new ArrayList<>();
        private final String failsForce;
        private final Runnable onFirstOpen;
        private boolean first = true;

        Seen(String failsForce, Runnable onFirstOpen) {
            this.failsForce = failsForce;
            this.onFirstOpen = onFirstOpen;
        }

        static Seen quiet() {
            return new Seen("", () -> {});
        }

        private static Path recordBeside(Path file) {
            return Files.isDirectory(file)
                   ? file.resolve("record.json")
                   : file.resolveSibling("record.json");
        }

        @Override
        public Result<DiskRecordWriter.Channel> open(Path file) {
            var kind = Files.isDirectory(file) ? "dir" : "file";

            if (first) {
                first = false;
                onFirstOpen.run();
            }
            return Result.success(new DiskRecordWriter.Channel() {
                @Override
                public Result<Unit> force() {
                    events.add("force-" + kind + (Files.exists(recordBeside(file)) ? "-after-record" : "-before-record"));
                    return kind.equals(failsForce)
                           ? HostError.Unreadable.unreadable(file.toString(), "I/O error").result()
                           : Result.success(unit());
                }

                @Override
                public Result<Unit> close() {
                    events.add("close-" + kind);
                    return Result.success(unit());
                }
            });
        }
    }

    @Test
    void theFileIsForcedBeforeTheRecordExistsAndTheDirectoryAfterAndBothAreClosed(@TempDir Path dir) throws Exception {
        ticket(dir);
        var seen = Seen.quiet();

        DiskRecordWriter.diskRecordWriter(dir, seen).write(SealFixture.TICKET, bytes(FIRST)).unwrap();

        assertThat(seen.events).containsExactly("force-file-before-record", "close-file", "force-dir-after-record", "close-dir");
    }

    @Test
    void aForceThatFailsLeavesNoRecordAndStillClosesTheChannel(@TempDir Path dir) throws Exception {
        var ticket = ticket(dir);
        var seen = new Seen("file", () -> {});

        var written = DiskRecordWriter.diskRecordWriter(dir, seen).write(SealFixture.TICKET, bytes(FIRST));

        assertThat(written.isFailure()).isTrue();
        assertThat(seen.events).contains("close-file");
        assertThat(names(ticket)).doesNotContain("record.json");
    }

    @Test
    void aFailedDirectorySyncReportsFailureLeavesTheRecordAndTheNextWriteIsRefusedWithTheFirstBytesIntact(@TempDir Path dir) throws Exception {
        var ticket = ticket(dir);
        var first = DiskRecordWriter.diskRecordWriter(dir, new Seen("dir", () -> {})).write(SealFixture.TICKET, bytes(FIRST));

        var next = DiskRecordWriter.diskRecordWriter(dir).write(SealFixture.TICKET, bytes(SECOND));

        assertThat(first.isFailure()).isTrue();
        assertThat(UnitFixture.causeOf(next)).isInstanceOf(UnitError.AlreadySealed.class);
        assertThat(Files.readAllBytes(ticket.resolve("record.json"))).isEqualTo(FIRST);
        assertThat(names(ticket)).containsExactly("record.json");
    }

    @Test
    void aWriterThatPassedTheCheckBeforeTheOtherPublishedIsRefusedAtThePublishAndTheFirstRecordStays(@TempDir Path dir) throws Exception {
        var ticket = ticket(dir);
        var other = DiskRecordWriter.diskRecordWriter(dir);
        var seen = new Seen("", () -> other.write(SealFixture.TICKET, bytes(SECOND)).unwrap());

        var loser = DiskRecordWriter.diskRecordWriter(dir, seen).write(SealFixture.TICKET, bytes(FIRST));

        assertThat(UnitFixture.causeOf(loser)).isInstanceOf(UnitError.AlreadySealed.class);
        assertThat(Files.readAllBytes(ticket.resolve("record.json"))).isEqualTo(SECOND);
        assertThat(names(ticket)).containsExactly("record.durable", "record.json");
    }

    @Test
    void manyWritersRacingOnOneTicketLeaveExactlyOneRecordAndOneWinner(@TempDir Path dir) throws Exception {
        var ticket = ticket(dir);
        var writers = 8;
        var start = new CountDownLatch(1);
        var results = new ConcurrentHashMap<Integer, Result<Unit>>();
        var threads = new ArrayList<Thread>();

        for (var n = 0; n < writers; n++) {
            var number = n;
            var body = ("{\"writer\":" + number + "}").getBytes(StandardCharsets.UTF_8);

            threads.add(Thread.ofPlatform().start(() -> results.put(number, raced(dir, start, body))));
        }
        start.countDown();
        for (var thread : threads) {
            thread.join();
        }

        var winners = results.entrySet().stream().filter(entry -> entry.getValue().isSuccess()).map(entry -> entry.getKey()).toList();
        assertThat(winners).hasSize(1);
        assertThat(Files.readString(ticket.resolve("record.json"))).isEqualTo("{\"writer\":" + winners.getFirst() + "}");
        assertThat(names(ticket)).containsExactly("record.durable", "record.json");
    }

    private static Result<Unit> raced(Path dir, CountDownLatch start, byte[] body) {
        try {
            start.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return DiskRecordWriter.diskRecordWriter(dir).write(SealFixture.TICKET, bytes(body));
    }
}
