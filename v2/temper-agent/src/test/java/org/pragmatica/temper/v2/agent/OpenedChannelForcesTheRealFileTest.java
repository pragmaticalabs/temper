package org.pragmatica.temper.v2.agent;

import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import org.pragmatica.temper.v2.agent.adapter.DiskRecordWriter.Opened;
import org.pragmatica.temper.v2.agent.unit.UnitError;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// F3 of the round-2 review: the production channel (`Opened`) is the one place a force reaches the disk, and the writer tests see
/// it only through a fake. Here a REAL `FileChannel` is wrapped in `Opened`. A force of a channel that was closed fails
/// (a closed-channel error, reported as `RecordNotWritten`), so a `force()` that does not call `channel.force(true)` succeeds on
/// it and the test goes red; the same for `close()` that does not close the channel.
class OpenedChannelForcesTheRealFileTest {
    private static FileChannel open(Path file) throws Exception {
        return FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
    }

    @Test
    void forceReachesTheRealChannelSoAClosedChannelFailsItWithTheTypedCause(@TempDir Path dir) throws Exception {
        var file = dir.resolve("record.json");
        var channel = open(file);
        channel.close();

        var forced = new Opened(channel, file).force();

        assertThat(forced.isFailure()).isTrue();
        assertThat(UnitFixture.causeOf(forced)).isInstanceOf(UnitError.RecordNotWritten.class);
    }

    @Test
    void forceOfAnOpenChannelSucceedsAndLeavesItOpen(@TempDir Path dir) throws Exception {
        var file = dir.resolve("record.json");

        try (var channel = open(file)) {
            var forced = new Opened(channel, file).force();

            assertThat(forced.isSuccess()).isTrue();
            assertThat(channel.isOpen()).isTrue();
        }
    }

    @Test
    void closeClosesTheRealChannel(@TempDir Path dir) throws Exception {
        var file = dir.resolve("record.json");
        var channel = open(file);

        var closed = new Opened(channel, file).close();

        assertThat(closed.isSuccess()).isTrue();
        assertThat(channel.isOpen()).isFalse();
        assertThat(Files.exists(file)).isTrue();
    }
}
