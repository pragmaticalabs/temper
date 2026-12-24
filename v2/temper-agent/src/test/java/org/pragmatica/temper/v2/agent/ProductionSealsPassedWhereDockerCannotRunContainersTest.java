package org.pragmatica.temper.v2.agent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.AgentSeams;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.unit.FindingsSource;
import org.pragmatica.temper.v2.agent.unit.RecordFindings;
import org.pragmatica.temper.v2.agent.window.WindowSample;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.ManifestResult;
import org.pragmatica.temper.v2.protocol.record.Summary;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;

/// #513 (C-T513, level A; was #489's C-T434-2 pin): production probes docker at every ticket's start, so a ticket's verdict depends on the probe outcome. Agent 7156 sealed (under C-T434-2 that was switched off; #413 is fixed by #520 and the probe is back, an image missing from the host is a host fault that refuses offers, `ImageGate`) every exit-0 ticket `LOST(docker-unavailable)` on hosts whose job uid
/// cannot start a container (`docker run` fails with `Interactive authentication required`: runc's systemd driver asks polkit), tickets that never used docker included. This drives a ticket through the wiring
/// `AgentMain.run` builds over the docker settings of `AgentSeams.production()`: its start, its unit (exit 0 over green counts) and its seal. The image commands succeed, `docker run` fails as on those hosts.
class ProductionSealsPassedWhereDockerCannotRunContainersTest {
    private static final String ENDED = UnitShowFixture.ended("success", "exited", 0);
    private static final String IDENTIFIED = UnitShowFixture.identified(StopFixture.FRAGMENT, StopFixture.INVOCATION, StopFixture.CGROUP);
    private static final String SCOPE_FAILURE = "docker: Error response from daemon: failed to create task for container: OCI runtime create failed: runc create failed: "
                                                + "unable to start container process: unable to start unit \"docker-0123abcd.scope\": Interactive authentication required.";
    private static final RecordFindings GREEN = RecordFindings.recordFindings(Counts.counts(Counts.PluginCount.pluginCount(5, 0), Counts.PluginCount.pluginCount(0, 0)),
                                                                              ManifestResult.unspecified(),
                                                                              Summary.empty());
    private static final int SECONDS = 20;

    /// The production wiring's docker settings over the seams the fixture filled: the one place the fixture's `agentSeams` (docker neither kept nor probed) is made production-shaped.
    private static AgentSeams productionDocker(AgentSeams seams) {
        var production = AgentSeams.production();

        return new AgentSeams(seams.runner(),
                              seams.git(),
                              seams.stopping(),
                              seams.alarms(),
                              seams.findings(),
                              seams.prepareDeadline(),
                              seams.preparations(),
                              seams.clock(),
                              production.dockerChecked(),
                              production.dockerProbed(),
                              seams.gitScoped());
    }

    private static WindowSample grantedNow(WindowSample baseline) {
        return WindowSample.windowSample(UtcInstant.utcInstant(Instant.now()).unwrap(), baseline.vmstat(), baseline.roots(), baseline.queueOomLocal(), baseline.docker(), baseline.beside());
    }

    @Test
    void anExitZeroTicket_sealsLostDockerUnavailable_onAHostWhoseDockerCannotRunAContainer(@TempDir Path root, @TempDir Path state) throws Exception {
        var host = SealFixture.of(root, ENDED);
        var id = SealFixture.TICKET;
        var holder = new ProductionWiringFixture[1];
        var containerRuns = new AtomicInteger();
        CommandRunner docker = argv -> hostAnswer(host, holder, id, containerRuns, argv);

        holder[0] = new ProductionWiringFixture(state, docker, host.root(), Option.some((FindingsSource) (ticket, spec) -> Result.success(GREEN)), ProductionSealsPassedWhereDockerCannotRunContainersTest::productionDocker);
        var wiring = holder[0];

        wiring.grantedWithDeadline(id, grantedNow(host.windows().baseline().unwrap()), 3600);
        var loop = wiring.loopReplying(ProductionWiringFixture.running(List.of(id)));

        assertThat(StartPathFixture.pollsUntil(loop, () -> wiring.has(id, BookPaths.DURABLE), SECONDS)).as("the ticket seals").isTrue();
        var record = BookStores.MAPPER.readString(Files.readString(wiring.ticket(id).resolve(BookPaths.SEALED)), TicketRecord.class).unwrap();

        assertThat(VerdictRules.verdict(record).unwrap().text()).as("exit 0 over green counts, but the probe's container did not start: never PASSED (C-T513, #413 fixed by #520)").startsWith("LOST(docker-unavailable");
        assertThat(containerRuns.get()).as("production runs the probe's container at a ticket's start (C-T513)").isEqualTo(1);
    }

    /// The second input of #489, seen live: a ticket the agent did not start itself (one the pre-#434 agent started, adopted here) has no probe outcome file at all. No outcome, missing included, is a verdict input (C-T434-2): exit 0 over green counts seals `PASSED`, not `LOST(docker-probe-infra)`.
    @Test
    void anAdoptedExitZeroTicket_withNoProbeOutcomeRecorded_sealsLostDockerProbeInfra(@TempDir Path root, @TempDir Path state) throws Exception {
        var host = SealFixture.of(root, ENDED);
        var id = SealFixture.TICKET;
        var holder = new ProductionWiringFixture[1];
        var containerRuns = new AtomicInteger();
        CommandRunner docker = argv -> hostAnswer(host, holder, id, containerRuns, argv);

        holder[0] = new ProductionWiringFixture(state, docker, host.root(), Option.some((FindingsSource) (ticket, spec) -> Result.success(GREEN)), ProductionSealsPassedWhereDockerCannotRunContainersTest::productionDocker);
        var wiring = holder[0];

        wiring.started(id, grantedNow(host.windows().baseline().unwrap()));
        var loop = wiring.loopReplying(ProductionWiringFixture.running(List.of(id)));

        assertThat(StartPathFixture.pollsUntil(loop, () -> wiring.has(id, BookPaths.DURABLE), SECONDS)).as("the adopted ticket seals").isTrue();
        assertThat(wiring.has(id, BookPaths.DOCKER_PROBE)).as("no probe outcome was ever recorded for it").isFalse();
        var record = BookStores.MAPPER.readString(Files.readString(wiring.ticket(id).resolve(BookPaths.SEALED)), TicketRecord.class).unwrap();

        assertThat(VerdictRules.verdict(record).unwrap().text()).as("exit 0 over green counts; PASSED needs a probe that passed, and none was recorded (C-414-1)").startsWith("LOST(docker-probe-infra");
        assertThat(containerRuns.get()).as("an adopted ticket is not probed by this agent").isZero();
    }

    private static Result<CommandOutput> hostAnswer(SealFixture host, ProductionWiringFixture[] wiring, TicketId id, AtomicInteger containerRuns, List<String> argv) {
        var line = String.join(" ", argv);

        if (argv.getFirst().equals("docker") && argv.get(3).equals("run")) {
            containerRuns.incrementAndGet();
        }
        if (argv.getFirst().equals("docker")) {
            return Result.success(argv.get(3).equals("run")
                                  ? CommandOutput.commandOutput(125, SCOPE_FAILURE)
                                  : CommandOutput.commandOutput(0, "[]"));
        }
        // The read by name that looks for a unit to pick up (temper#568): none until one is run; a run one is recorded.
        if (line.contains(",Environment ")) {
            return Result.success(CommandOutput.commandOutput(0, "LoadState=not-found\n"));
        }
        if (line.contains("systemd-run")) {
            return Result.success(CommandOutput.commandOutput(0, ""));
        }
        return argv.contains("temper-job-" + id.value()) && !unitRecorded(wiring[0], id)
               ? Result.success(CommandOutput.commandOutput(0, IDENTIFIED))
               : host.runner().run(argv);
    }

    private static boolean unitRecorded(ProductionWiringFixture wiring, TicketId id) {
        return wiring != null && wiring.has(id, BookPaths.UNIT);
    }
}
