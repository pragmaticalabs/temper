package org.pragmatica.temper.v2.cli.github;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.cli.Cli;
import org.pragmatica.temper.v2.cli.gate.Gateway;
import org.pragmatica.temper.v2.protocol.accept.AcceptAnswer;
import org.pragmatica.temper.v2.protocol.accept.AcceptAnswer.Outcome;
import org.pragmatica.temper.v2.protocol.accept.AcceptVerdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.github.GhWorld.*;
import static org.pragmatica.temper.v2.cli.github.Gates.PR;
import static org.pragmatica.temper.v2.cli.github.Gates.row;

/// The verbs `gate`, `enqueue` and `accept` reach their commands through `Cli.run` (S7 WP3 U4): the arguments are parsed to a typed call or
/// refused as usage (30) before any gateway is built or any gh run; a gateway that cannot be built is a refusal naming why, with no gh contact.
class CliGateDispatchTest {
    @TempDir
    Path tmp;

    private GhWorld green() {
        return create(tmp).runs(H1, "build completed success " + T0 + " " + T0, "test completed success " + T0 + " " + T0);
    }

    private static Gateway over(GhWorld world, FixedAccepts accepts) {
        return Gateway.gateway(BASE, world.github(), accepts);
    }

    @Test
    void gate_reachesTheGateCommand() {
        var world = green().set("draft", "false");
        var accepts = FixedAccepts.holding(row(PR, H1, AcceptVerdict.ACCEPT));

        var answer = Cli.run(List.of("gate", "7", H1), () -> Result.success(over(world, accepts)));

        assertThat(answer.code()).isEqualTo(0);
        assertThat(answer.out()).startsWith("GO 7 " + H1);
    }

    @Test
    void enqueue_reachesTheEnqueueCommand_pinnedToTheArgumentSha() {
        var world = green();
        var accepts = FixedAccepts.holding(row(PR, H1, AcceptVerdict.ACCEPT));

        var answer = Cli.run(List.of("enqueue", "7", H1), () -> Result.success(over(world, accepts)));

        assertThat(answer.code()).isEqualTo(0);
        assertThat(world.state().getProperty("queued_oid", "")).isEqualTo(H1);
    }

    @Test
    void accept_reachesTheAcceptCommand_withByAndReport() {
        var world = green();
        var stored = Result.success(AcceptAnswer.acceptAnswer(Outcome.WRITTEN, row(PR, H1, AcceptVerdict.REJECT)));
        var accepts = FixedAccepts.posting(stored);

        var answer = Cli.run(List.of("accept", "7", H1, "REJECT", "--by", "reviewer", "--report", "reports/r.md"),
                             () -> Result.success(over(world, accepts)));

        assertThat(answer.code()).isEqualTo(0);
        assertThat(accepts.posted).hasSize(1);
        assertThat(accepts.posted.getFirst().verdict()).isEqualTo(AcceptVerdict.REJECT);
        assertThat(accepts.posted.getFirst().by()).isEqualTo("reviewer");
        assertThat(accepts.posted.getFirst().report()).isEqualTo("reports/r.md");
    }

    @Test
    void badArguments_areUsage30_beforeAnyGatewayIsBuilt() {
        var asked = new AtomicInteger();
        var bad = List.of(List.of("gate"),
                          List.of("gate", "x", H1),
                          List.of("gate", "7"),
                          List.of("gate", "7", "abc123"),
                          List.of("gate", "7", H1, "extra"),
                          List.of("enqueue", "7"),
                          List.of("enqueue", "7", "not-a-sha"),
                          List.of("accept", "7", H1, "MAYBE", "--by", "a", "--report", "r"),
                          List.of("accept", "7", H1, "ACCEPT"),
                          List.of("accept", "7", H1, "ACCEPT", "--by", "a"),
                          List.of("accept", "7", H1, "ACCEPT", "--report", "r", "--by"));

        for (var args : bad) {
            var answer = Cli.run(args, () -> {
                asked.incrementAndGet();
                return Causes.cause("never").result();
            });

            assertThat(answer.code()).as(args.toString()).isEqualTo(30);
            assertThat(answer.out()).as(args.toString()).isEmpty();
            assertThat(answer.err()).as(args.toString()).contains("usage");
        }
        assertThat(asked.get()).isZero();
    }

    @Test
    void aGatewayThatCannotBeBuilt_isRefusedNamingWhy_noGhRun() {
        var world = green();

        var answer = Cli.run(List.of("gate", "7", H1), () -> Causes.cause("TEMPER_URL is not set").result());

        assertThat(answer.code()).isEqualTo(30);
        assertThat(answer.err()).contains("TEMPER_URL is not set");
        assertThat(world.calls()).isEmpty();
    }

    @Test
    void version_isNeverGatedOnAGateway() {
        var answer = Cli.run(List.of("--version"), () -> Causes.cause("no config").result());

        assertThat(answer.code()).isEqualTo(0);
        assertThat(answer.out()).isEqualTo(Cli.VERSION + "\n");
    }
}
