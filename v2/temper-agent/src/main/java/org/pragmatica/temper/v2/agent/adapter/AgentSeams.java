package org.pragmatica.temper.v2.agent.adapter;

import java.time.Duration;
import java.util.function.Consumer;

import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.temper.v2.agent.book.UnitStop;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.unit.FindingsSource;
import org.pragmatica.temper.v2.agent.unit.TicketAlarm;
import org.pragmatica.temper.v2.protocol.check.Components;


/// What `AgentMain.assemble` takes from outside instead of making it: the command seam every `systemctl`, `systemd-run` and window read goes
/// through, the decoration of the unit stop (production: the identity stop as it is), the sink of the seal sweep's alarms (production: the
/// journal line) and the findings of an ended run (production: `FindingsSource.unproduced()`, S4's reports are not wired, so an ended unit seals with
/// its findings `not produced` and no record carries a made-up zero, C-SEAL-FINDINGS). A test builds the production wiring through `AgentMain` and fills the four with its own,
/// so no part of the wiring is re-assembled by hand (C-V234-R1 item 4).
public record AgentSeams(CommandRunner runner,
                         Fn1<UnitStop, UnitStop> stopping,
                         Consumer<TicketAlarm> alarms,
                         FindingsSource findings) {
    public AgentSeams(CommandRunner runner,
                      Fn1<UnitStop, UnitStop> stopping,
                      Consumer<TicketAlarm> alarms,
                      FindingsSource findings) {
        this.runner = runner;
        this.stopping = stopping;
        this.alarms = alarms;
        this.findings = findings;
        Components.nonNull(this);
    }

    public static AgentSeams agentSeams(CommandRunner runner,
                                        Fn1<UnitStop, UnitStop> stopping,
                                        Consumer<TicketAlarm> alarms,
                                        FindingsSource findings) {
        return new AgentSeams(runner, stopping, alarms, findings);
    }

    /// STUB SEAM (red only): how long a source may take to prepare before the start gives it up.
    public static final Duration PREPARE_DEADLINE = Duration.ofMinutes(10);

    public AgentSeams withPrepareDeadline(Duration deadline) {
        return this;
    }

    /// The production seams: the bounded host runner, the stop undecorated, the alarm on stderr (the unit's journal), no findings yet.
    public static AgentSeams production() {
        return agentSeams(HostAdapters.boundedRunner(AgentMain.COMMAND_LIMIT),
                          stop -> stop,
                          alarm -> System.err.println("temper-agent alarm raised: " + alarm.line()),
                          FindingsSource.unproduced());
    }
}
