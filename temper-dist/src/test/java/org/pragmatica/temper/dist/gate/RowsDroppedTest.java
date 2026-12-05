package org.pragmatica.temper.dist.gate;

import java.nio.file.Files;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// C-V2-TIERS §13.4 (delta r2.2, E2d/E2e/E3/E4; `feat/v2-s0g3` paragraph): the per-host first-act staging, the `when` numbering of the
/// step table, `host-steps.rows` and `hosts.map` are dropped. A rows file that still carries one is refused by name, and the two files
/// are gone from the directory. `host-gates.rows` is not regenerated here: U §5's rows are not yet written in `.rows` form.
class RowsDroppedTest {
    static final String ROWS = GateData.read("host-gates.rows");
    static final String ENTRY = GateData.read("entry-points.rows");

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
}
