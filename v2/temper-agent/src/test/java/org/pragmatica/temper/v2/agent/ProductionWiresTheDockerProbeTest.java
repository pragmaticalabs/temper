package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.time.Clock;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.AgentMain;
import org.pragmatica.temper.v2.agent.adapter.AgentSeams;
import org.pragmatica.temper.v2.agent.adapter.BackgroundProbe;
import org.pragmatica.temper.v2.agent.adapter.ProbeFile;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.unit.DockerProbe;
import org.pragmatica.temper.v2.agent.unit.PinnedImage;
import org.pragmatica.temper.v2.agent.unit.TicketProbe;

import static org.assertj.core.api.Assertions.assertThat;

/// #414: the fakes record `passed` through `TicketProbe.recording`, so a production wiring that used it would pass every other test. This one pins the wiring itself. C-T513 (reverses C-T434-2, #489): #413 is closed as fixed by #520, so
/// `AgentSeams.production()` keeps the images (the image puller: `dockerChecked`) and probes docker at a ticket's start (`dockerProbed` on);
/// the seams a test builds do neither; the probed docker, where a test asks for it, is the `BackgroundProbe`, never the recording one. Turning the probe off in production again is a change to this test.
class ProductionWiresTheDockerProbeTest {
    @Test
    void production_keepsTheImages_probesDocker_andATestsSeamsDoNeither() {
        var test = AgentSeams.agentSeams(command -> Result.success(CommandOutput.commandOutput(0, "")),
                                         command -> Result.success(CommandOutput.commandOutput(0, "")),
                                         stop -> stop,
                                         alarm -> {},
                                         Option.none(),
                                         AgentSeams.PREPARE_DEADLINE,
                                         Option.none(),
                                         Clock.systemUTC());

        assertThat(AgentSeams.production().dockerChecked()).as("production keeps the images").isTrue();
        assertThat(AgentSeams.production().dockerProbed()).as("production probes docker at a ticket's start (C-T513: #413 fixed by #520)").isTrue();
        assertThat(test.dockerChecked()).as("a test's seams keep no images").isFalse();
        assertThat(test.dockerProbed()).as("a test's seams do not probe").isFalse();
        assertThat(test.withDocker(false, true).dockerProbed()).as("the probe is one call away, for a test about it").isTrue();
    }

    @Test
    void theProbedDocker_isTheBackgroundProbe_theUnprobedOne_recordsPassed(@TempDir Path tickets) {
        var store = ProbeFile.probeFile(tickets);
        var probe = DockerProbe.dockerProbe(command -> Result.success(CommandOutput.commandOutput(0, "")), "1002", PinnedImage.REQUIRED, PinnedImage.POSTGRES, store, alarm -> {});

        assertThat(AgentMain.ticketProbe(true, store, probe)).isInstanceOf(BackgroundProbe.class);
        assertThat(AgentMain.ticketProbe(false, store, probe)).isNotInstanceOf(BackgroundProbe.class);
        assertThat(List.of(TicketProbe.recording(store))).hasSize(1);
    }
}
