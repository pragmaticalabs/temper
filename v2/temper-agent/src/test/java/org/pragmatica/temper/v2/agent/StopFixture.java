package org.pragmatica.temper.v2.agent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.UnitIdentities;
import org.pragmatica.temper.v2.agent.book.UnitIdentity;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.unit.UnitError;
import org.pragmatica.temper.v2.agent.unit.UnitManager;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Unit.unit;

/// A unit on a fake host that answers `systemctl --user show`, `stop` and `reset-failed`, keeps every command in the order it
/// was asked, and the identities the agent recorded in memory: the identity-checked stop and the start are driven over it.
final class StopFixture implements RendersEnvironment {
    static final TicketId TICKET = TicketId.fromWire("t00000000001");
    static final String NAME = "temper-job-t00000000001";
    static final String FRAGMENT = "/run/user/1001/systemd/transient/temper-job-t00000000001.service";
    static final String INVOCATION = "0f1e2d3c4b5a69788796a5b4c3d2e1f0";
    static final String CGROUP = "/temper.slice/temper-job-t00000000001.service";
    static final UnitManager MANAGER = new UnitManager(UnitFixture.UID);
    /// The line the host sees for `systemctl --user <rest>` addressed to MANAGER.
    static final String CTL = "env XDG_RUNTIME_DIR=/run/user/" + UnitFixture.UID + " systemctl --user ";
    static final UnitIdentity STARTED = UnitIdentity.unitIdentity(NAME, FRAGMENT, INVOCATION).unwrap();

    final List<String> commands = new ArrayList<>();
    final Identities identities = new Identities();
    private String show = UnitShowFixture.identified(FRAGMENT, INVOCATION, CGROUP);
    private int stopExit = 0;
    private Option<String> runFails = Option.none();

    /// The unit the host holds is this `show` text.
    StopFixture showing(String text) {
        show = text;
        return this;
    }

    StopFixture stopExits(int code) {
        stopExit = code;
        return this;
    }

    /// Every command of this verb cannot be started.
    StopFixture cannotRun(String verb) {
        runFails = Option.some(verb);
        return this;
    }

    boolean stopped() {
        return commands.stream().anyMatch(command -> command.contains(" stop ") || command.contains(" reset-failed "));
    }

    @Override
    public Result<CommandOutput> run(List<String> argv) {
        var line = String.join(" ", argv);

        commands.add(line);
        return runFails.filter(line::contains).isPresent()
               ? HostError.NotRun.notRun(line, "cannot start").result()
               : Result.success(CommandOutput.commandOutput(exitOf(line), line.contains(" show ") ? shown(line) : ""));
    }

    /// The read by name that looks for a unit to pick up (temper#568) finds none until one was run.
    private String shown(String line) {
        return line.contains(",Environment ") && commands.stream().noneMatch(command -> command.contains(" systemd-run "))
               ? "LoadState=not-found\n"
               : show;
    }

    private int exitOf(String line) {
        return line.contains(" stop ") ? stopExit : 0;
    }

    /// The identities in memory; an unreadable one fails its read.
    static final class Identities implements UnitIdentities {
        final Map<String, UnitIdentity> held = new HashMap<>();
        private boolean unreadable;

        Identities holding(UnitIdentity identity) {
            held.put(TICKET.value(), identity);
            return this;
        }

        Identities unreadable() {
            unreadable = true;
            return this;
        }

        @Override
        public Result<Option<UnitIdentity>> find(TicketId id) {
            return unreadable
                   ? HostError.Unreadable.unreadable("unit.json", "permission denied").result()
                   : Result.success(Option.option(held.get(id.value())));
        }

        @Override
        public Result<Unit> record(TicketId id, UnitIdentity identity) {
            return held.putIfAbsent(id.value(), identity) == null
                   ? Result.success(unit())
                   : UnitError.AlreadyRecorded.alreadyRecorded(id.value(), "unit.json").result();
        }
    }
}
