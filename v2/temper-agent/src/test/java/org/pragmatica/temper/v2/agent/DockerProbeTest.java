package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.adapter.ProbeFile;
import org.pragmatica.temper.v2.agent.adapter.ProbedFindings;
import org.pragmatica.temper.v2.agent.book.ProbeOutcome;
import org.pragmatica.temper.v2.agent.book.ProbeStore;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.unit.DockerProbe;
import org.pragmatica.temper.v2.agent.unit.TicketAlarm;
import org.pragmatica.temper.v2.agent.unit.FindingsSource;
import org.pragmatica.temper.v2.agent.unit.PinnedImage;
import org.pragmatica.temper.v2.agent.unit.RecordFindings;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.ManifestResult;
import org.pragmatica.temper.v2.protocol.record.Summary;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.verdict.CauseTable;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;

/// #414 (C-414-1 part 1): the docker probe starts and removes a container at the ticket's start, never pulls, and records its outcome; a host whose runtime cannot place a container
/// (#413: `docker info` answers, `docker run` fails on the cgroup scope) seals no ticket `PASSED`, and the host is alarmed, not drained; a missing probe image is infra, not a capability failure.
class DockerProbeTest {
    private static final TicketId ID = SealFixture.TICKET;
    private static final String SCOPE_FAILURE = "docker: Error response from daemon: failed to create task for container: OCI runtime create failed: runc create failed: "
                                                + "unable to start container process: unable to start unit \"docker-0123abcd.scope\" (properties [{Name:Description Value:\"libcontainer container 0123abcd\"}]): "
                                                + "Interactive authentication required.";

    /// A runner that answers `docker info` (the daemon is up) and fails `docker run`, and remembers every command.
    private static final class Docker implements CommandRunner {
        final List<List<String>> commands = new ArrayList<>();
        private final int runExit;
        private final String runOutput;

        Docker(int runExit, String runOutput) {
            this.runExit = runExit;
            this.runOutput = runOutput;
        }

        @Override
        public Result<CommandOutput> run(List<String> argv) {
            commands.add(argv);
            return Result.success(argv.contains("info") || argv.contains("inspect")
                                  ? CommandOutput.commandOutput(0, "[]")
                                  : CommandOutput.commandOutput(runExit, runOutput));
        }
    }

    private static final class Memory implements ProbeStore {
        final Map<String, ProbeOutcome> held = new HashMap<>();

        @Override
        public Result<Option<ProbeOutcome>> find(TicketId id) {
            return Result.success(Option.option(held.get(id.value())));
        }

        @Override
        public Result<Unit> record(TicketId id, ProbeOutcome outcome) {
            held.put(id.value(), outcome);
            return Result.success(Unit.unit());
        }
    }

    private static final RecordFindings GREEN = RecordFindings.recordFindings(Counts.counts(Counts.PluginCount.pluginCount(5, 0), Counts.PluginCount.pluginCount(0, 0)),
                                                                              ManifestResult.unspecified(),
                                                                              Summary.empty());

    private static TicketRecord sealed(Path root, ProbeOutcome outcome) {
        var store = new Memory();
        store.held.put(ID.value(), outcome);
        var fixture = SealFixture.of(root, UnitShowFixture.ended("success", "exited", 0))
                                 .findings(ProbedFindings.probedFindings((id, spec) -> Result.success(GREEN), store));

        fixture.sealer().seal(fixture.job(false));

        return BookStores.MAPPER.readString(new String(fixture.written.getFirst().bytes(), StandardCharsets.UTF_8), TicketRecord.class).unwrap();
    }

    private static DockerProbe probe(CommandRunner runner, ProbeStore store, List<TicketAlarm> alarms) {
        return DockerProbe.dockerProbe(runner, "1002", PinnedImage.REQUIRED, PinnedImage.POSTGRES, store, alarms::add);
    }

    @Test
    void theProbeStartsAndRemovesAContainer_onTheJobUidsSocket_andNeverPulls() {
        var docker = new Docker(0, "");

        var done = probe(docker, new Memory(), new ArrayList<>()).probe(ID);

        assertThat(done.isSuccess()).isTrue();
        assertThat(docker.commands.getLast()).containsSubsequence("-H", "unix:///run/user/1002/docker.sock", "run", "--rm", "--pull=never", "--entrypoint", "true", PinnedImage.POSTGRES.reference());
        assertThat(docker.commands).as("both pinned images are inspected first").hasSize(3);
    }

    @Test
    void aContainerThatStarts_recordsPassed_andRaisesNoAlarm() {
        var store = new Memory();
        var alarms = new ArrayList<TicketAlarm>();

        probe(new Docker(0, ""), store, alarms).probe(ID);

        assertThat(store.held.get(ID.value()).kind()).isEqualTo(ProbeOutcome.Kind.PASSED);
        assertThat(alarms).isEmpty();
    }

    /// The #413 input: the daemon answers `docker info`, `docker run` fails on the cgroup scope.
    @Test
    void theScopeFailureOf413_isUnavailable_andAlarmed() {
        var store = new Memory();
        var alarms = new ArrayList<TicketAlarm>();

        probe(new Docker(125, SCOPE_FAILURE), store, alarms).probe(ID);

        assertThat(store.held.get(ID.value()).kind()).isEqualTo(ProbeOutcome.Kind.UNAVAILABLE);
        assertThat(store.held.get(ID.value()).reason()).contains("Interactive authentication required");
        assertThat(alarms).singleElement().satisfies(alarm -> assertThat(alarm.step()).isEqualTo("docker-unavailable"));
    }

    @Test
    void aMissingPinnedImage_isInfra_notACapabilityFailure_andIsNotPulled() {
        var store = new Memory();
        var commands = new ArrayList<List<String>>();
        CommandRunner noImage = argv -> {
            commands.add(argv);
            return Result.success(CommandOutput.commandOutput(1, "Error: No such image"));
        };

        probe(noImage, store, new ArrayList<>()).probe(ID);

        assertThat(store.held.get(ID.value()).kind()).isEqualTo(ProbeOutcome.Kind.INFRA);
        assertThat(store.held.get(ID.value()).reason()).contains(PinnedImage.POSTGRES.reference());
        assertThat(commands).as("the probe never pulls or runs").noneMatch(command -> command.contains("pull") || command.contains("run"));
    }

    /// The production runner kills a command past its deadline and answers a failure: a hung `docker` is `infra` (LOST(docker-probe-infra)), never `passed`, and never holds the probe.
    @Test
    void aDockerThatCannotBeRunOrHangsPastItsDeadline_isInfra_neverPassed(@TempDir Path root) {
        var store = new Memory();

        probe(command -> Causes.cause("docker image inspect: timed out after 30 s").result(), store, new ArrayList<>()).probe(ID);

        assertThat(store.held.get(ID.value()).kind()).isEqualTo(ProbeOutcome.Kind.INFRA);
        assertThat(VerdictRules.verdict(sealed(root, store.held.get(ID.value()))).unwrap().text()).isEqualTo("LOST(docker-probe-infra)");
    }

    @Test
    void anOutcomeAlreadyRecorded_isKept_andNothingRunsAgain() {
        var store = new Memory();
        var docker = new Docker(0, "");
        store.held.put(ID.value(), ProbeOutcome.probeOutcome(ProbeOutcome.Kind.UNAVAILABLE, "earlier"));

        probe(docker, store, new ArrayList<>()).probe(ID);

        assertThat(docker.commands).isEmpty();
        assertThat(store.held.get(ID.value()).reason()).isEqualTo("earlier");
    }

    @Test
    void theOutcomeIsDurable_writeOnce_andReadBack(@TempDir Path tickets) throws Exception {
        Files.createDirectories(tickets.resolve(ID.value()));
        var file = ProbeFile.probeFile(tickets);
        var outcome = ProbeOutcome.probeOutcome(ProbeOutcome.Kind.UNAVAILABLE, "unable to start unit");

        assertThat(file.find(ID).unwrap().isPresent()).isFalse();
        assertThat(file.record(ID, outcome).isSuccess()).isTrue();
        assertThat(file.find(ID).unwrap().unwrap()).isEqualTo(outcome);
        assertThat(file.record(ID, ProbeOutcome.passed()).isFailure()).as("written once").isTrue();
        assertThat(new String(Files.readAllBytes(tickets.resolve(ID.value()).resolve("docker-probe")), StandardCharsets.UTF_8)).contains("\"kind\":\"unavailable\"").contains("unable to start unit");
    }

    /// The seal is the enforcer: an `exited(0)` ticket whose probe failed is `LOST(docker-unavailable)`, its counts stay readable, and the cause row names it.
    @Test
    void aTicketWhoseProbeFailed_neverSealsPassed(@TempDir Path root) {
        var record = sealed(root, ProbeOutcome.probeOutcome(ProbeOutcome.Kind.UNAVAILABLE, "unable to start unit docker-0123abcd.scope"));

        var verdict = VerdictRules.verdict(record).unwrap();

        assertThat(verdict.text()).isEqualTo("LOST(docker-unavailable)");
        assertThat(record.counts().testcases()).as("counts stay readable").isEqualTo(5);
        assertThat(CauseTable.cause(record, verdict).text()).isEqualTo("docker-unavailable");
    }

    @Test
    void aTicketWhoseProbePassed_keepsTheJobsOwnVerdict(@TempDir Path root) {
        assertThat(VerdictRules.verdict(sealed(root, ProbeOutcome.passed())).unwrap().text()).isEqualTo("PASSED");
    }

    /// C-414-1 ruling 1 (lead): a probe that could not judge (image missing) still blocks PASSED, with its own cause apart from `docker-unavailable`.
    @Test
    void aTicketWhoseProbeWasBlind_neverSealsPassed_andNamesItsOwnCause(@TempDir Path root) {
        var record = sealed(root, ProbeOutcome.probeOutcome(ProbeOutcome.Kind.INFRA, "image missing"));

        var verdict = VerdictRules.verdict(record).unwrap();

        assertThat(verdict.text()).isEqualTo("LOST(docker-probe-infra)");
        assertThat(CauseTable.cause(record, verdict).text()).isEqualTo("docker-probe-infra");
    }

    /// PASSED requires a probe that passed: a ticket with no outcome recorded, or one whose outcome cannot be read, is `LOST(docker-probe-infra)` too.
    @Test
    void aTicketWithNoProbeOutcome_neverSealsPassed(@TempDir Path root) {
        var fixture = SealFixture.of(root, UnitShowFixture.ended("success", "exited", 0))
                                 .findings(ProbedFindings.probedFindings((id, spec) -> Result.success(GREEN), new Memory()));

        fixture.sealer().seal(fixture.job(false));

        var record = BookStores.MAPPER.readString(new String(fixture.written.getFirst().bytes(), StandardCharsets.UTF_8), TicketRecord.class).unwrap();
        assertThat(VerdictRules.verdict(record).unwrap().text()).isEqualTo("LOST(docker-probe-infra)");
        assertThat(record.cause().or("")).contains("no probe outcome recorded");
    }

    @Test
    void aTicketWhoseProbeOutcomeCannotBeRead_neverSealsPassed(@TempDir Path root) {
        var unreadable = new ProbeStore() {
            @Override
            public Result<Option<ProbeOutcome>> find(TicketId id) {
                return Causes.cause("docker-probe is cut off").result();
            }

            @Override
            public Result<Unit> record(TicketId id, ProbeOutcome outcome) {
                return Result.success(Unit.unit());
            }
        };
        var fixture = SealFixture.of(root, UnitShowFixture.ended("success", "exited", 0))
                                 .findings(ProbedFindings.probedFindings((id, spec) -> Result.success(GREEN), unreadable));

        fixture.sealer().seal(fixture.job(false));

        var record = BookStores.MAPPER.readString(new String(fixture.written.getFirst().bytes(), StandardCharsets.UTF_8), TicketRecord.class).unwrap();
        assertThat(VerdictRules.verdict(record).unwrap().text()).isEqualTo("LOST(docker-probe-infra)");
        assertThat(record.cause().or("")).contains("probe outcome unreadable");
    }

    /// Only an `exited(0)` is gated: a red exit keeps the job's own cause, whatever the probe found.
    @Test
    void aRedExit_keepsTheJobsOwnCause_whateverTheProbeFound() {
        var store = new Memory();
        store.held.put(ID.value(), ProbeOutcome.probeOutcome(ProbeOutcome.Kind.UNAVAILABLE, "unable to start unit"));
        var job = new FindingsSource() {
            @Override
            public Result<RecordFindings> findings(TicketId id, Option<Spec> spec) {
                return Result.success(GREEN);
            }

            @Override
            public Option<String> cause(TicketId id, Option<Spec> spec, Exit exit) {
                return Option.some("toolchain-missing: mvn");
            }
        };

        assertThat(ProbedFindings.probedFindings(job, store).cause(ID, Option.none(), Exit.Exited.exited(7)).or("")).isEqualTo("toolchain-missing: mvn");
    }
}
