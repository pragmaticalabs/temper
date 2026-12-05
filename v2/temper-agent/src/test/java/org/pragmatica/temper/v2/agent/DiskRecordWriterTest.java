package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.adapter.DiskRecordWriter;
import org.pragmatica.temper.v2.agent.book.RecordBytes;
import org.pragmatica.temper.v2.agent.seam.HostError;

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
        return Files.createDirectories(dir.resolve("t1"));
    }

    @Test
    void theFileHoldsExactlyTheBytesItWasGivenAndNoSiblingIsLeft(@TempDir Path dir) throws Exception {
        var ticket = ticket(dir);

        DiskRecordWriter.diskRecordWriter(dir).write(SealFixture.TICKET, bytes(FIRST)).unwrap();

        assertThat(Files.readAllBytes(ticket.resolve("record.json"))).isEqualTo(FIRST);
        try (var files = Files.list(ticket)) {
            assertThat(files.map(path -> path.getFileName().toString()).toList()).containsExactly("record.json");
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
}
