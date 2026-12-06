package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostError;

import static org.assertj.core.api.Assertions.assertThat;

/// N3 (c) at the sweep's own read (C-V234-R1 item 4), through the wiring `AgentMain` builds: the sweep reads a started ticket's unit through the
/// manager of the job uid (`TEMPER_AGENT_UID` 1001 here), never the agent's own. A host that knows the unit only under the user manager of 1001
/// seals it; a host that knows it only under another manager's does not, and the sweep raises the alarm that names the ticket. PIN: both pass at the
/// base (the sweep took the manager already); the fixture builds through `AgentMain`, so a wiring that hands the sweep another manager fails the first.
class SealSweepReadsTheUnitUnderTheJobUidManagerTest {
    private static final String ENDED = UnitShowFixture.ended("success", "exited", 0);

    private static CommandRunner onlyUnder(SealFixture host, String uid) {
        return argv -> argv.contains("temper-job-" + SealFixture.TICKET.value()) && !argv.contains("XDG_RUNTIME_DIR=/run/user/" + uid)
                       ? HostError.NotRun.notRun(String.join(" ", argv), "the unit is not under this manager").<CommandOutput> result()
                       : host.runner().run(argv);
    }

    @Test
    void aUnitThatLivesUnderTheJobUidManager_isSealedByTheSweep(@TempDir Path root, @TempDir Path state) throws IOException {
        var host = SealFixture.of(root, ENDED);
        var wiring = new ProductionWiringFixture(state, onlyUnder(host, "1001"), host.root());

        wiring.started(SealFixture.TICKET, host.windows().baseline().unwrap());
        wiring.loopReplying(ProductionWiringFixture.running(List.of(SealFixture.TICKET))).pollOnce();

        assertThat(wiring.has(SealFixture.TICKET, BookPaths.DURABLE)).as("record.durable").isTrue();
        assertThat(wiring.alarms).as("the alarms").isEmpty();
    }

    @Test
    void aUnitThatLivesUnderAnotherManager_isNotSealed_andTheAlarmNamesTheTicket(@TempDir Path root, @TempDir Path state) throws IOException {
        var host = SealFixture.of(root, ENDED);
        var wiring = new ProductionWiringFixture(state, onlyUnder(host, "1002"), host.root());

        wiring.started(SealFixture.TICKET, host.windows().baseline().unwrap());
        wiring.loopReplying(ProductionWiringFixture.running(List.of(SealFixture.TICKET))).pollOnce();

        assertThat(wiring.has(SealFixture.TICKET, BookPaths.SEALED)).as("record.json").isFalse();
        assertThat(wiring.alarms.stream().map(alarm -> alarm.ticket()).toList()).as("the ticket the alarm names").containsExactly(Option.some(SealFixture.TICKET));
    }
}
