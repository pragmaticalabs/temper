package org.pragmatica.temper.v2.agent.adapter;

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


/// What `AgentMain.assemble` takes from outside instead of making it: the command seam every `systemctl`, `systemd-run` and window read goes
/// through, the one every `git` call of a job's workspace goes through, the decoration of the unit stop (production: the identity stop as it is), the sink of the seal sweep's alarms (production: the
/// journal line) and the findings of an ended run (production: `FindingsSource.unproduced()`, S4's reports are not wired, so an ended unit seals with
/// its findings `not produced` and no record carries a made-up zero, C-SEAL-FINDINGS). A test builds the production wiring through `AgentMain` and fills the four with its own,
/// so no part of the wiring is re-assembled by hand (C-V234-R1 item 4). `prepareDeadline` bounds the preparation of a job's workspace (`JobSources`): a test that
/// holds a preparation shortens it; `preparations` is the workspace step itself, `none` in production (`JobSources`), and a test that is about something other than the source of
/// a job gives the one that has every workspace made.
public record AgentSeams(CommandRunner runner,
                         CommandRunner git,
                         Fn1<UnitStop, UnitStop> stopping,
                         Consumer<TicketAlarm> alarms,
                         FindingsSource findings,
                         Duration prepareDeadline,
                         Option<Preparations> preparations) {
    /// The deadline of the preparation of a workspace in production (MARKED GUESS: a bundle of 64 MiB fetched over the controller's link and the git calls that
    /// follow, each bounded by `SourceWorkspace.GIT_DEADLINE`, finish well inside it; it is above the unit's start and below any run deadline a submit gives).
    public static final Duration PREPARE_DEADLINE = Duration.ofMinutes(10);

    public AgentSeams(CommandRunner runner,
                      CommandRunner git,
                      Fn1<UnitStop, UnitStop> stopping,
                      Consumer<TicketAlarm> alarms,
                      FindingsSource findings,
                      Duration prepareDeadline,
                      Option<Preparations> preparations) {
        this.runner = runner;
        this.git = git;
        this.stopping = stopping;
        this.alarms = alarms;
        this.findings = findings;
        this.prepareDeadline = prepareDeadline;
        this.preparations = preparations;
        Components.nonNull(this);
    }

    public static AgentSeams agentSeams(CommandRunner runner,
                                        CommandRunner git,
                                        Fn1<UnitStop, UnitStop> stopping,
                                        Consumer<TicketAlarm> alarms,
                                        FindingsSource findings) {
        return new AgentSeams(runner, git, stopping, alarms, findings, PREPARE_DEADLINE, Option.none());
    }

    /// The same seams whose preparation of a workspace is given up after `deadline`.
    public AgentSeams withPrepareDeadline(Duration deadline) {
        return new AgentSeams(runner, git, stopping, alarms, findings, deadline, preparations);
    }

    /// The same seams whose workspaces are made by `made` instead of `JobSources`.
    public AgentSeams withPreparations(Preparations made) {
        return new AgentSeams(runner, git, stopping, alarms, findings, prepareDeadline, Option.some(made));
    }

    /// The seams whose git runs through the same command seam as everything else (a test scripts both with one runner).
    public static AgentSeams agentSeams(CommandRunner runner,
                                        Fn1<UnitStop, UnitStop> stopping,
                                        Consumer<TicketAlarm> alarms,
                                        FindingsSource findings) {
        return agentSeams(runner, runner, stopping, alarms, findings);
    }

    /// The production seams: the bounded host runner, the bounded git runner (`SourceWorkspace.GIT_DEADLINE`: a fetch of a bundle outlasts a `systemctl`), the stop undecorated, the alarm on stderr (the unit's journal), no findings yet.
    public static AgentSeams production() {
        return agentSeams(HostAdapters.boundedRunner(AgentMain.COMMAND_LIMIT),
                          HostAdapters.boundedRunner(SourceWorkspace.GIT_DEADLINE),
                          stop -> stop,
                          alarm -> System.err.println("temper-agent alarm raised: " + alarm.line()),
                          FindingsSource.unproduced());
    }
}
