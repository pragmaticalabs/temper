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

/// #414: the fakes record `passed` through `TicketProbe.recording`, so a production wiring that used it would pass every other test. This one pins the wiring itself: `AgentSeams.production()` asks for the
/// checked docker (the image puller and the background probe), the seams a test builds do not, and the checked docker is the `BackgroundProbe`, never the recording one.
class ProductionWiresTheDockerProbeTest {
    @Test
    void production_checksDocker_andATestsSeamsDoNot() {
        var test = AgentSeams.agentSeams(command -> Result.success(CommandOutput.commandOutput(0, "")),
                                         command -> Result.success(CommandOutput.commandOutput(0, "")),
                                         stop -> stop,
                                         alarm -> {},
                                         Option.none(),
                                         AgentSeams.PREPARE_DEADLINE,
                                         Option.none(),
                                         Clock.systemUTC());

        assertThat(AgentSeams.production().dockerChecked()).as("production").isTrue();
        assertThat(test.dockerChecked()).as("a test's seams").isFalse();
    }

    @Test
    void theCheckedDocker_isTheBackgroundProbe_theUncheckedOne_recordsPassed(@TempDir Path tickets) {
        var store = ProbeFile.probeFile(tickets);
        var probe = DockerProbe.dockerProbe(command -> Result.success(CommandOutput.commandOutput(0, "")), "1002", PinnedImage.REQUIRED, PinnedImage.POSTGRES, store, alarm -> {});

        assertThat(AgentMain.ticketProbe(true, store, probe)).isInstanceOf(BackgroundProbe.class);
        assertThat(AgentMain.ticketProbe(false, store, probe)).isNotInstanceOf(BackgroundProbe.class);
        assertThat(List.of(TicketProbe.recording(store))).hasSize(1);
    }
}
