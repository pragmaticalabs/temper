package org.pragmatica.temper.dist.gate;

import java.nio.file.Files;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// C-V2-TIERS §13.4 (delta r2.2, E2d/E2e/E3/E4; `feat/v2-s0g3` paragraph): the per-host first-act staging, the `when` numbering of the
/// step table, `host-steps.rows` and `hosts.map` are dropped. A rows file that still carries one is refused by name, and the two files
/// are gone from the directory. `host-gates.rows` is not regenerated here: U §5's rows are not yet written in `.rows` form.
class RowsDroppedTest {
    static final String ROWS = GateData.read("host-gates.rows");
    static final String ENTRY = GateData.read("entry-points.rows");

    /// bigbang-plan.md §1: the ten rows the big-bang drops, named here independently of `RowsLint.DROPPED_IDS`.
    static final List<String> BIGBANG_DROPPED = List.of("sockwatch-stop",
                                                        "aether-terminate",
                                                        "v1-closed-read",
                                                        "controller-hosts-read",
                                                        "v1-controller-restart",
                                                        "kiln-stop",
                                                        "temper-pg-recreate",
                                                        "s3a-rollback",
                                                        "temperd-stop",
                                                        "unseed");
    /// C-V224-GUESSES: the uid model is off the cutover path, so `host-gates.rows` carries none of U §5's rows.
    static final List<String> U_ROWS = List.of("job-start", "job-once", "job-end", "job-stop", "job-clean");

    static final String ENTRY_WITH_FROM_STAGE = "\nid: zz-entry\nwhat: x\nhosts: bigboy from S3A\nsteps: no\ngate: no\nfence: x\nenforcer: x\nread: x\n";

    @Test
    void aFirstActLine_isRefusedByName() {
        assertThat(RowsLint.entryPoints(ENTRY + "\nfirst-act: bigboy | S3A | 1 | x | y\n")).anyMatch(e -> e.contains("first-act line is dropped"));
    }

    @Test
    void aStepLineWithAWhenNumber_isRefusedByName_inEveryRowsFile() {
        var step = "\nstep: S0 | cloudbb-10 | 2 | ops/phase0/C1.sh | C1\n";

        assertThat(RowsLint.entryPoints(ENTRY + step)).anyMatch(e -> e.contains("step line is dropped"));
        assertThat(RowsLint.rows(ROWS + step)).anyMatch(e -> e.contains("step line is dropped"));
    }

    @Test
    void aHostsPartWithAFromStage_isRefusedByName() {
        assertThat(RowsLint.entryPoints(ENTRY + ENTRY_WITH_FROM_STAGE)).anyMatch(e -> e.contains("from-stage is dropped"));
    }

    @Test
    void hostStepsRows_andHostsMap_areGone() {
        assertThat(Files.exists(GateData.ROWS_DIR.resolve("host-steps.rows"))).as("host-steps.rows").isFalse();
        assertThat(Files.exists(GateData.ROWS_DIR.resolve("hosts.map"))).as("hosts.map").isFalse();
    }

    @Test
    void eachBigbangDroppedRow_isAbsent_fromBothRowsFiles() {
        for (var id : BIGBANG_DROPPED) {
            var token = Pattern.compile("(?<![A-Za-z0-9_-])" + Pattern.quote(id) + "(?![A-Za-z0-9_-])");

            assertThat(ROWS.lines().anyMatch(l -> l.equals("id: " + id))).as("host-gates.rows row " + id).isFalse();
            assertThat(token.matcher(ROWS).find()).as("host-gates.rows text names " + id).isFalse();
            assertThat(token.matcher(ENTRY).find()).as("entry-points.rows text names " + id).isFalse();
        }
    }

    @Test
    void noURow_isInHostGatesRows() {
        for (var id : U_ROWS) {
            assertThat(ROWS.lines().anyMatch(l -> l.equals("id: " + id))).as("host-gates.rows row " + id).isFalse();
        }
    }

    @Test
    void noMapLine_isInEitherRowsFile() {
        assertThat(ENTRY.lines().filter(l -> l.startsWith("map: ")).toList()).as("entry-points.rows map: lines").isEmpty();
        assertThat(ROWS.lines().filter(l -> l.startsWith("map: ")).toList()).as("host-gates.rows map: lines").isEmpty();
    }

    @Test
    void aMapLine_isRefusedAsAnUnknownKey() {
        var map = "\nmap: bigboy | bigboy-aether aether | bigboy-temper temper\n";

        assertThat(RowsLint.entryPoints(ENTRY + map)).anyMatch(e -> e.contains("unknown key 'map'"));
        assertThat(RowsLint.rows(ROWS + map)).anyMatch(e -> e.contains("unknown key 'map'"));
    }
}
