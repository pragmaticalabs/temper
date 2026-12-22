package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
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
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.adapter.ImageGate;
import org.pragmatica.temper.v2.agent.adapter.Failures;
import org.pragmatica.temper.v2.agent.adapter.ImagePuller;
import org.pragmatica.temper.v2.agent.adapter.ProbedFindings;
import org.pragmatica.temper.v2.agent.book.ProbeOutcome;
import org.pragmatica.temper.v2.agent.book.ProbeStore;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.unit.DockerProbe;
import org.pragmatica.temper.v2.agent.unit.PinnedImage;
import org.pragmatica.temper.v2.agent.unit.RecordFindings;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.ManifestResult;
import org.pragmatica.temper.v2.protocol.record.Summary;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;

/// #414 (C-414-2 amendment 1), the enforcer of the background pull: ONE fake docker is shared by the puller and the probe. The images are absent: ticket 1 starts and seals
/// `LOST(docker-probe-infra)` with the host alarm up; the puller's first pull fails and its retry succeeds, the alarm clears; ticket 2 starts and seals `PASSED`.
class PullThenProbeTest {
    private static final TicketId ID = SealFixture.TICKET;
    private static final RecordFindings GREEN = RecordFindings.recordFindings(Counts.counts(Counts.PluginCount.pluginCount(5, 0), Counts.PluginCount.pluginCount(0, 0)),
                                                                              ManifestResult.unspecified(),
                                                                              Summary.empty());

    /// The host's docker: holds what was pulled and tagged, fails the first pull, runs a container only when the image is there.
    private static final class Docker implements CommandRunner {
        private final List<String> present = new ArrayList<>();
        private int pullsThatFail = 1;

        @Override
        public Result<CommandOutput> run(List<String> argv) {
            var verb = argv.get(3);
            var target = argv.getLast();

            return Result.success(switch (verb) {
                case "image" -> answer(present.contains(target), "Error: No such image");
                case "pull" -> pulled(target);
                case "run" -> answer(present.contains(target), "Unable to find image locally");
                default -> answer(true, "");
            });
        }

        private CommandOutput pulled(String target) {
            if (pullsThatFail-- > 0) {
                return answer(false, "Error: connection refused");
            }
            present.add(target);
            return answer(true, "");
        }

        private static CommandOutput answer(boolean ok, String failure) {
            return CommandOutput.commandOutput(ok ? 0 : 1, ok ? "" : failure);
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

    private static String verdictOf(Path root, DockerProbe probe, Memory store) {
        probe.probe(ID);
        var fixture = SealFixture.of(root, UnitShowFixture.ended("success", "exited", 0))
                                 .findings(ProbedFindings.probedFindings((id, spec) -> Result.success(GREEN), store));

        fixture.sealer().seal(fixture.job(false));

        var record = BookStores.MAPPER.readString(new String(fixture.written.getFirst().bytes(), StandardCharsets.UTF_8), TicketRecord.class).unwrap();
        return VerdictRules.verdict(record).unwrap().text();
    }

    @Test
    void ticketWhileAbsent_sealsInfra_thenTheRetryPulls_andTheNextTicketPasses(@TempDir Path first, @TempDir Path second) {
        var docker = new Docker();
        var failures = Failures.failures();
        var puller = ImagePuller.imagePuller(docker, "1002", PinnedImage.REQUIRED, failures::record, failures::clear, ImageGate.unguarded());
        var firstStore = new Memory();
        var secondStore = new Memory();

        assertThat(puller.attempt()).as("the first pull fails").isFalse();
        assertThat(failures.listed()).as("alarm up").singleElement().asString().contains("docker-probe-infra");
        assertThat(verdictOf(first, DockerProbe.dockerProbe(docker, "1002", PinnedImage.REQUIRED, PinnedImage.POSTGRES, firstStore, failures::record), firstStore))
                .as("ticket 1, images absent").isEqualTo("LOST(docker-probe-infra)");
        assertThat(failures.listed()).as("still up").isNotEmpty();

        assertThat(puller.attempt()).as("the retry succeeds").isTrue();
        assertThat(failures.listed()).as("alarm cleared").isEmpty();
        assertThat(verdictOf(second, DockerProbe.dockerProbe(docker, "1002", PinnedImage.REQUIRED, PinnedImage.POSTGRES, secondStore, failures::record), secondStore))
                .as("ticket 2, images present").isEqualTo("PASSED");
    }
}
