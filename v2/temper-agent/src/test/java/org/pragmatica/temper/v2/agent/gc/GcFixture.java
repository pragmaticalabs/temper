package org.pragmatica.temper.v2.agent.gc;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;

import org.pragmatica.lang.Option;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;

final class GcFixture {
    static final Instant ACK = Instant.parse("2026-12-01T00:00:00Z");
    static final Duration KEEP = Duration.ofHours(6);

    private GcFixture() {}

    static GcTicket acked(String id, String bundle) {
        return GcTicket.gcTicket(id, some(ACK), some(ACK.minusSeconds(60)), some(bundle));
    }

    static GcTicket unacked(String id, String bundle) {
        return GcTicket.gcTicket(id, none(), some(ACK.minusSeconds(60)), some(bundle));
    }

    static GcTicket live(String id, String bundle) {
        return GcTicket.gcTicket(id, none(), Option.none(), some(bundle));
    }

    static Path made(Path root, String directory, String name) throws IOException {
        var dir = Files.createDirectories(root.resolve(directory).resolve(name));

        Files.writeString(dir.resolve("f"), "x");
        return dir;
    }
}
