package org.pragmatica.temper.v2.cli.adapter;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.CopyOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.wait.WaitEnd;
import org.pragmatica.temper.v2.protocol.wait.WaitResult;

import static org.assertj.core.api.Assertions.assertThat;

/// L4 (C-V214D): the result file is reported written only after it is durable, the file forced (`force(true)`, data and
/// metadata) AND the directory entry of the rename synced. The channels are recorded with their argument (C-V211E F8), so
/// `force(false)`, a missing force and a missing directory sync are each visible; a failed directory sync is a failure, not a write.
class ResultFileDurabilityTest {
    @TempDir
    Path dir;

    private final List<String> events = new ArrayList<>();

    private static WaitResult result() {
        var at = UtcInstant.fromWire("2026-12-05T10:00:00Z");

        return WaitResult.waitResult(WaitEnd.USAGE, List.of(), List.of(), at, at).unwrap();
    }

    private ResultFile.Opener recording(Path target, boolean failDirectory) {
        return (path, options) -> new RecordingChannel(FileChannel.open(path, options),
                                                       (_, metaData) -> events.add(describe(path, target, metaData)),
                                                       failDirectory && Files.isDirectory(path));
    }

    private static String describe(Path opened, Path target, boolean metaData) {
        return (Files.isDirectory(opened) ? "dir" : "file")
               + ".force(" + metaData + ")"
               + " targetExists=" + Files.exists(target)
               + " tempExists=" + Files.exists(target.resolveSibling(target.getFileName() + ".tmp"));
    }

    @Test
    void write_forcesTheFileWithMetadata_thenSyncsTheDirectoryAfterTheRename() throws Exception {
        var target = dir.resolve("result.json");

        assertThat(ResultFile.write(target, result(), recording(target, false)).isSuccess()).isTrue();
        assertThat(events).containsExactly("file.force(true) targetExists=false tempExists=true",
                                           "dir.force(true) targetExists=true tempExists=false");
    }

    @Test
    void write_movesTheTempFileOverTheTarget_withAtomicMove() {
        var target = dir.resolve("result.json");
        var moves = new ArrayList<List<CopyOption>>();
        ResultFile.Mover recording = (from, to, options) -> {
            moves.add(List.of(options));
            return Files.move(from, to, options);
        };

        assertThat(ResultFile.write(target, result(), ResultFile.REAL, recording).isSuccess()).isTrue();
        assertThat(moves).hasSize(1);
        assertThat(moves.get(0)).contains(StandardCopyOption.ATOMIC_MOVE);
    }

    @Test
    void failedDirectorySync_isAFailure_notAWrite() {
        var target = dir.resolve("result.json");
        var written = ResultFile.write(target, result(), recording(target, true));

        assertThat(written.isFailure()).isTrue();
        assertThat(events).hasSize(2);
    }

    @Test
    void failedDirectorySync_doesNotHideTheCause() {
        var target = dir.resolve("result.json");
        var message = ResultFile.write(target, result(), recording(target, true))
                                .fold(cause -> cause.message(), _ -> "written");

        assertThat(message).contains("injected force failure");
    }

    @Test
    void productionWrite_stillWritesTheFile_throughTheRealOpener() throws IOException {
        var target = dir.resolve("real.json");

        assertThat(ResultFile.write(target, result()).isSuccess()).isTrue();
        assertThat(Files.readString(target)).contains("usage");
    }
}
