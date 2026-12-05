package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.pragmatica.temper.v2.agent.adapter.DiskRecordWriter.Opened;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// F8 of the round-2 review: the production channel forces with `force(true)`, so the file's length and times are on the disk with
/// its bytes. A real channel cannot show the flag; `Opened` takes any `FileChannel`, so a channel that records its argument can.
class OpenedForcesWithMetadataTest {
    @Test
    void theProductionChannelForcesWithMetadata() {
        var channel = new RecordingChannel();

        new Opened(channel, Path.of("record.json")).force().unwrap();

        assertThat(channel.forced).containsExactly(true);
    }
}
