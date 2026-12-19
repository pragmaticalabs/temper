package org.pragmatica.temper.v2.agent.adapter;

import java.time.Clock;
import java.time.Duration;
import java.util.function.Consumer;

import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.book.UnitStop;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.unit.FindingsSource;
import org.pragmatica.temper.v2.agent.unit.Preparations;
import org.pragmatica.temper.v2.agent.unit.TicketAlarm;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.verdict.SealBound;


/// What `AgentMain.assemble` takes from outside instead of making it: the command seam every `systemctl`, `systemd-run` and window read goes
/// through, the one every `git` call of a job's workspace goes through, the decoration of the unit stop (production: the identity stop as it is), the sink of the seal sweep's alarms (production: the
/// journal line) and the findings of an ended run (production: `none`, `AgentMain` makes `ReportFindings` over the workspaces it prepares, which is where the reports of an ended unit are;
/// a test that is about something other than the reports gives the source that answers its own). A test builds the production wiring through `AgentMain` and fills the four with its own,
/// so no part of the wiring is re-assembled by hand (C-V234-R1 item 4). `prepareDeadline` bounds the preparation of a job's workspace (`JobSources`): a test that
/// holds a preparation shortens it; `preparations` is the workspace step itself, `none` in production (`JobSources`), and a test that is about something other than the source of
/// a job gives the one that has every workspace made. `dockerChecked` (#414, production only) starts `ImagePuller`; `dockerProbed` probes docker at every ticket's start (`BackgroundProbe`) and is off in production while #413 is open (C-T434-2, #489): a ticket's verdict then never depends on a docker probe outcome. A test that is about something other than docker gets the probe that records `passed` (`TicketProbe.recording`), and one about docker builds its own. `clock` is the clock the seal's hang guard on a unit that does not reach its end state counts by (I-W1, `UnitSettle`): a test gives one it moves.
public record AgentSeams(CommandRunner runner,
                         CommandRunner git,
                         Fn1<UnitStop, UnitStop> stopping,
                         Consumer<TicketAlarm> alarms,
                         Option<FindingsSource> findings,
                         Duration prepareDeadline,
                         Option<Preparations> preparations,
                         Clock clock,
                         boolean dockerChecked,
                         boolean dockerProbed) {
    /// The deadline of the preparation of a workspace in production (MARKED GUESS: a bundle of 64 MiB fetched over the controller's link and the git calls that
    /// follow, each bounded by `SourceWorkspace.GIT_DEADLINE`, finish well inside it; it is above the unit's start and below any run deadline a submit gives).
    public static final Duration PREPARE_DEADLINE = SealBound.PREPARE;
    /// Production probes docker at a ticket's start: OFF while #413 is open (C-T434-2, #489). On hosts whose job uid cannot start a container the probe sealed every exit-0 ticket
    /// `LOST(docker-unavailable)`, tickets that never used docker included; the images stay kept. Turning it on is this constant and `ProductionWiresTheDockerProbeTest`.
    public static final boolean DOCKER_PROBED_AT_TICKET_START = false;

    public AgentSeams(CommandRunner runner,
                      CommandRunner git,
                      Fn1<UnitStop, UnitStop> stopping,
                      Consumer<TicketAlarm> alarms,
                      Option<FindingsSource> findings,
                      Duration prepareDeadline,
                      Option<Preparations> preparations,
                      Clock clock,
                      boolean dockerChecked,
                      boolean dockerProbed) {
        this.runner = runner;
        this.git = git;
        this.stopping = stopping;
        this.alarms = alarms;
        this.findings = findings;
        this.prepareDeadline = prepareDeadline;
        this.preparations = preparations;
        this.clock = clock;
        this.dockerChecked = dockerChecked;
        this.dockerProbed = dockerProbed;
        Components.nonNull(this);
    }

    /// A test fills the seams it is about: the git seam (one runner scripts both with `runner, runner`), the deadline of a preparation and the workspace step itself.
    public static AgentSeams agentSeams(CommandRunner runner,
                                        CommandRunner git,
                                        Fn1<UnitStop, UnitStop> stopping,
                                        Consumer<TicketAlarm> alarms,
                                        Option<FindingsSource> findings,
                                        Duration prepareDeadline,
                                        Option<Preparations> preparations,
                                        Clock clock) {
        return new AgentSeams(runner,
                              git,
                              stopping,
                              alarms,
                              findings,
                              prepareDeadline,
                              preparations,
                              clock,
                              false,
                              false);
    }

    /// The same seams with the images kept (`dockerChecked`: `ImagePuller` starts) and the docker probe at every ticket's start (`dockerProbed`: `BackgroundProbe`) as given.
    public AgentSeams withDocker(boolean checked, boolean probed) {
        return new AgentSeams(runner,
                              git,
                              stopping,
                              alarms,
                              findings,
                              prepareDeadline,
                              preparations,
                              clock,
                              checked,
                              probed);
    }

    /// The production seams (images kept, docker NOT probed at a ticket's start until #413's host fix: C-T434-2, #489; the one place that decides it is `DOCKER_PROBED_AT_TICKET_START`): the bounded host runner, the bounded git runner (`SourceWorkspace.GIT_DEADLINE`: a fetch of a bundle outlasts a `systemctl`), the stop undecorated, the alarm on stderr (the unit's journal), the findings from the reports (`AgentMain`).
    public static AgentSeams production() {
        return agentSeams(HostAdapters.boundedRunner(AgentMain.COMMAND_LIMIT),
                          HostAdapters.boundedRunner(SourceWorkspace.GIT_DEADLINE),
                          stop -> stop,
                          alarm -> System.err.println("temper-agent alarm raised: " + alarm.line()),
                          Option.none(),
                          PREPARE_DEADLINE,
                          Option.none(),
                          HostClock.system()).withDocker(true, DOCKER_PROBED_AT_TICKET_START);
    }
}
