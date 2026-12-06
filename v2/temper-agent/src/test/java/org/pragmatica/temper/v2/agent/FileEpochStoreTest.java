package org.pragmatica.temper.v2.agent;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.FileEpochStore;

import static org.assertj.core.api.Assertions.assertThat;

/// The epoch survives restarts (design 5.1: `~/.temper/epoch`); none yet reads 0, and a file that is not a number is a failure,
/// never a quiet 0 (a quiet 0 would let the next answer's epoch be adopted over a real one).
class FileEpochStoreTest {
    @Test
    void absentFile_readsZero_noneYet(@TempDir Path dir) {
        assertThat(FileEpochStore.fileEpochStore(dir.resolve(".temper")).read().unwrap()).isEqualTo(0L);
    }

    @Test
    void written_isReadBack_afterARestart(@TempDir Path dir) throws Exception {
        var state = dir.resolve(".temper");

        FileEpochStore.fileEpochStore(state).write(7).unwrap();

        assertThat(FileEpochStore.fileEpochStore(state).read().unwrap()).isEqualTo(7L);
        assertThat(Files.readString(state.resolve("epoch")).trim()).isEqualTo("7");
    }

    @Test
    void garbage_isAFailure(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("epoch"), "seven");

        assertThat(FileEpochStore.fileEpochStore(dir).read().isFailure()).isTrue();
    }

    @Test
    void negative_isAFailure(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("epoch"), "-3");

        assertThat(FileEpochStore.fileEpochStore(dir).read().isFailure()).isTrue();
    }
}
