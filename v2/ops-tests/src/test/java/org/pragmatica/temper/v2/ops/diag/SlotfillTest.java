package org.pragmatica.temper.v2.ops.diag;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;

/// `ops/v2/diag/slotfill.py` (slot-fill latency from a host's bb-ticket-log.tsv): a cancelled row (granted "-", ended set) stops waiting
/// at its end, so the idle gap after it is not a fill; a ticket that really waits when a slot frees is a fill. The log path is argument 2.
/// Timestamps are relative to now because the script's window is "the last N minutes".
class SlotfillTest {
    static final Path SCRIPT = Path.of("..", "..", "ops", "v2", "diag", "slotfill.py").toAbsolutePath().normalize();

    @TempDir
    Path dir;

    private static String ago(int seconds) {
        return Instant.now().minusSeconds(seconds).truncatedTo(ChronoUnit.SECONDS).toString();
    }

    private String run(String... rows) throws IOException, InterruptedException {
        var log = dir.resolve("bb-ticket-log.tsv");
        var lines = new ArrayList<String>();

        lines.add("enqueued\tgranted\tended");
        lines.addAll(List.of(rows));
        Files.write(log, lines);
        var out = dir.resolve("out.txt");
        var builder = HermeticProcess.cleared(HermeticProcess.builder(List.of("python3", "-I", SCRIPT.toString(), "30", log.toString())));

        builder.environment().put("PATH", "/usr/bin:/bin");
        builder.redirectErrorStream(true).redirectOutput(out.toFile());
        var rc = HermeticProcess.start(builder).waitFor();

        assertThat(rc).as(Files.readString(out)).isZero();
        return Files.readString(out).strip();
    }

    @Test
    void cancelledRowThenIdleGapIsNotAFill() throws Exception {
        // A is cancelled 10 s after it queued; G1 ends with nobody queued; G2 is granted 280 s later with no wait.
        var out = run(ago(600) + "\t-\t" + ago(590),
                      ago(400) + "\t" + ago(400) + "\t" + ago(380),
                      ago(100) + "\t" + ago(100) + "\t" + ago(90));

        assertThat(out).isEqualTo("window 30m fills=0 p50=None p90=None");
    }

    @Test
    void ticketThatWaitedWhenASlotFreedIsAFill() throws Exception {
        // W queued at -390, G1 ended at -380, W granted at -375: a 5 s fill.
        var out = run(ago(400) + "\t" + ago(400) + "\t" + ago(380),
                      ago(390) + "\t" + ago(375) + "\t" + ago(370));

        assertThat(out).isEqualTo("window 30m fills=1 p50=5.0 p90=5.0");
    }
}
