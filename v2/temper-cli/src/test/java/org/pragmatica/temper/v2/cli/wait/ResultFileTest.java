package org.pragmatica.temper.v2.cli.wait;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.cli.adapter.ResultFile;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.wait.WaitResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.wait.WaitFixtures.*;

/// The result file is written whole or not at all (D:1394-1405): temp file in the same directory, fsync, atomic rename. The
/// finished file reads back as the same `WaitResult` through the protocol's own mapper; no `.tmp` is left behind.
class ResultFileTest {
    @TempDir
    Path dir;

    private static WaitResult sample() {
        var time = new FakeTime();

        return run(spec(MINUTE.multipliedBy(5), "a"), time, new ScriptedReads(time).ticket("a", at -> served(Verdict.Passed.passed())));
    }

    @Test
    void written_readsBackAsTheSameResult_andLeavesNoTemp() throws Exception {
        var target = dir.resolve("out").resolve("result.json");
        var written = sample();

        assertThat(ResultFile.write(target, written).isSuccess()).isTrue();
        var read = ProtocolJson.mapper().readString(Files.readString(target), WaitResult.class).unwrap();

        assertThat(read).isEqualTo(written);
        try (var names = Files.list(target.getParent())) {
            assertThat(names.map(path -> path.getFileName().toString()).toList()).containsExactly("result.json");
        }
    }

    @Test
    void rewrite_replacesTheFileWhole() throws Exception {
        var target = dir.resolve("result.json");

        Files.writeString(target, "stale");
        assertThat(ResultFile.write(target, sample()).isSuccess()).isTrue();
        assertThat(Files.readString(target)).startsWith("{");
        assertThat(List.of(dir.toFile().list())).containsExactly("result.json");
    }

    @Test
    void unwritableTarget_isATypedFailure() {
        var blocked = dir.resolve("file-not-dir");

        assertThat(org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> Files.writeString(blocked, "x"))).isEqualTo(blocked);
        assertThat(ResultFile.write(blocked.resolve("result.json"), sample()).isFailure()).isTrue();
    }

    @Test
    void aBlockedTemp_leavesThePreviousResultWhole_becauseTheWriteGoesThroughTheTemp() throws Exception {
        var target = dir.resolve("result.json");

        Files.writeString(target, "previous");
        Files.createDirectory(dir.resolve("result.json.tmp"));
        assertThat(ResultFile.write(target, sample()).isFailure()).isTrue();
        assertThat(Files.readString(target)).isEqualTo("previous");
    }
}
