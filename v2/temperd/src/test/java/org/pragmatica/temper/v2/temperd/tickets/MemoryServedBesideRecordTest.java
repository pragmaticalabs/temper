package org.pragmatica.temper.v2.temperd.tickets;

import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.TicketState.Ingested;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.temperd.tickets.TemperdHarness.*;

/// #470 through HTTP: a stored record's `mem_peak_bytes` and `mem_anon_end_bytes` are served in its `record` object as stored; a record without them (stored before the fields, or a figure that could not be read) serves them
/// absent, never 0.
class MemoryServedBesideRecordTest {
    private static final Instant SUBMITTED = Instant.now().minus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);

    @TempDir
    Path directory;

    private TemperdHarness harness;

    @BeforeEach
    void launch() throws Exception {
        harness = TemperdHarness.launch(directory);
    }

    @AfterEach
    void close() throws Exception {
        harness.close();
    }

    @Test
    void get_recordWithTheReadings_servesBothFigures() throws Exception {
        harness.insertTicket("tmeasured000", "lane-a", SUBMITTED, ingested("hash-measured"));
        harness.insertRecord("tmeasured000", "hash-measured",
                             record("tmeasured000", Exit.Exited.exited(0), Option.some(0), Option.none(), Option.some(3_000_000_000L), Option.some(1_200_000_000L)));

        var record = json(harness.get("/api/v1/tickets/tmeasured000", SUBMIT_KEY).body()).get("record");

        assertThat(record.get("mem_peak_bytes").asLong()).isEqualTo(3_000_000_000L);
        assertThat(record.get("mem_anon_end_bytes").asLong()).isEqualTo(1_200_000_000L);
    }

    @Test
    void get_recordWithoutTheReadings_servesThemAbsent_neverZero() throws Exception {
        harness.insertTicket("tunmeasured0", "lane-a", SUBMITTED, ingested("hash-unmeasured"));
        harness.insertRecord("tunmeasured0", "hash-unmeasured", record("tunmeasured0", Exit.Exited.exited(0), Option.some(0), Option.none()));

        var record = json(harness.get("/api/v1/tickets/tunmeasured0", SUBMIT_KEY).body()).get("record");

        assertThat(absent(record, "mem_peak_bytes")).isTrue();
        assertThat(absent(record, "mem_anon_end_bytes")).isTrue();
    }

    private static Ingested ingested(String hash) {
        return Ingested.ingested(hash, UtcInstant.fromWire(SUBMITTED.toString()));
    }
}
