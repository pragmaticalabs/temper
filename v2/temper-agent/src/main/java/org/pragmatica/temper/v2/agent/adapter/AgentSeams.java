package org.pragmatica.temper.v2.agent.adapter;

import java.util.function.Consumer;

import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.temper.v2.agent.book.UnitStop;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.unit.TicketAlarm;
import org.pragmatica.temper.v2.protocol.check.Components;


/// What `AgentMain.assemble` takes from outside instead of making it: the command seam every `systemctl`, `systemd-run` and window read goes
/// through, the decoration of the unit stop (production: the identity stop as it is), and the sink of the seal sweep's alarms (production: the
/// journal line). A test builds the production wiring through `AgentMain` and fills the three with its own, so no part of the wiring is
/// re-assembled by hand (C-V234-R1 item 4).
public record AgentSeams(CommandRunner runner, Fn1<UnitStop, UnitStop> stopping, Consumer<TicketAlarm> alarms) {
    public AgentSeams(CommandRunner runner, Fn1<UnitStop, UnitStop> stopping, Consumer<TicketAlarm> alarms) {
        this.runner = runner;
        this.stopping = stopping;
        this.alarms = alarms;
        Components.nonNull(this);
    }

    public static AgentSeams agentSeams(CommandRunner runner,
                                        Fn1<UnitStop, UnitStop> stopping,
                                        Consumer<TicketAlarm> alarms) {
        return new AgentSeams(runner, stopping, alarms);
    }

    /// The production seams: the bounded host runner, the stop undecorated, the alarm on stderr (the unit's journal).
    public static AgentSeams production() {
        return agentSeams(HostAdapters.boundedRunner(AgentMain.COMMAND_LIMIT),
                          stop -> stop,
                          alarm -> System.err.println("temper-agent alarm raised: " + alarm.line()));
    }
}
