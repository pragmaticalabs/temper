package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.protocol.record.MutantOutcome;
import org.pragmatica.temper.v2.protocol.record.MutateBlock.MutantRow;

import static org.assertj.core.api.Assertions.assertThat;

/// MU1: a row is `rows/<mid>.json`, whole, with no temp file left; an id that is not a plain name never leaves the directory.
class DiskRowSinkTest {
    @TempDir
    Path rows;

    @Test
    void aSealedRow_isOneWholeFile_andNoTempFileIsLeft() throws Exception {
        var sink = DiskRowSink.diskRowSink(rows.resolve("rows"));

        assertThat(sink.seal(MutantRow.mutantRow("m1", MutantOutcome.RED)).isSuccess()).isTrue();

        assertThat(Files.readString(rows.resolve("rows/m1.json"))).contains("\"id\":\"m1\"").contains("\"outcome\":\"RED\"");
        try (var names = Files.list(rows.resolve("rows"))) {
            assertThat(names.map(path -> path.getFileName().toString())).containsExactly("m1.json");
        }
    }

    @Test
    void anIdThatClimbsOutOfTheDirectory_isRefused() {
        var sink = DiskRowSink.diskRowSink(rows.resolve("rows"));

        assertThat(sink.seal(MutantRow.mutantRow("../escape", MutantOutcome.RED)).isFailure()).isTrue();
        assertThat(rows.resolve("escape.json")).doesNotExist();
    }
}
