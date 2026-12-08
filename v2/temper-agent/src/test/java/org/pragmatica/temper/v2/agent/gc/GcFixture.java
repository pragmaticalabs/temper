package org.pragmatica.temper.v2.agent.gc;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;

import org.pragmatica.lang.Option;

final class GcFixture {
    static final Instant ACK = Instant.parse("2026-12-01T00:00:00Z");
    static final Duration KEEP = Duration.ofHours(6);

    private GcFixture() {}

    static GcTicket acked(String id) {
        return GcTicket.acknowledged(id, ACK);
    }

    /// Unsettled (never acknowledged), born at [#ACK], its sealed record not stored since `sealed` (none: nothing sealed or already stored).
    static GcTicket unsettled(String id, Option<Instant> sealed) {
        return GcTicket.unsettled(id, ACK, sealed);
    }

    static Path made(Path root, String directory, String name) throws IOException {
        var dir = Files.createDirectories(root.resolve(directory).resolve(name));

        Files.writeString(dir.resolve("f"), "x");
        return dir;
    }
}
