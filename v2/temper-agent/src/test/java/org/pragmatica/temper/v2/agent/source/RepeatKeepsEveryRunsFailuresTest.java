package org.pragmatica.temper.v2.agent.source;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.ReportFindings;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;

/// C-V213-R1 item 3: with `--repeat` a failure in ANY run counts; the last run does not overwrite what an earlier run reported. The stub mvn fails
/// testcase `p.T#a` in run 1 and passes it in run 2 (both runs write the same report file, as Maven does), the real job.sh runs both, and the
/// findings are read the way the agent reads them: the counts are the sum over the runs (a guess, named in the PR body), and run 1's failure is in them.
class RepeatKeepsEveryRunsFailuresTest {
    private static final TicketId ID = TicketId.fromWire("t10000000001");

    @TempDir
    Path root;

    @Test
    void aFailureInTheFirstOfTwoRunsIsCountedAndTheSecondRunsPassIsToo() throws Exception {
        var fx = new JobFixture(root, Map.of()).mirrored();
        var workspace = root.resolve("w").resolve(ID.value());
        var out = root.resolve("o").resolve(ID.value());

        var where = List.of("--ws", workspace.toString(), "--out", out.toString());
        var prepared = fx.phase("prepare", fx.sha, Map.of(), where.toArray(String[]::new));
        var done = fx.phase("run", fx.sha, Map.of("STUB_REPORT_FAIL_RUN", "1"), List.of("--ws", workspace.toString(), "--out", out.toString(), "--runs", "2", "--", "test").toArray(String[]::new));
        var findings = ReportFindings.reportFindings(root.resolve("w"), root.resolve("o"), _ -> {}).findings(ID, Option.none()).unwrap();

        assertThat(prepared.exit()).as(prepared.output()).isZero();
        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(findings.counts().failed()).as("run 1's failure survives run 2's rewrite of the same report file").isEqualTo(1);
        assertThat(findings.counts().testcases()).as("one testcase in each of the two runs").isEqualTo(2);
        assertThat(findings.summary().failures()).containsExactly("p.T#a");
    }
}
