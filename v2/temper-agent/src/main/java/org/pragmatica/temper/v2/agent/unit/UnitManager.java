package org.pragmatica.temper.v2.agent.unit;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.temper.v2.agent.seam.Environment;
import org.pragmatica.temper.v2.protocol.check.Components;


/// The user manager a job unit lives under, named by the uid it runs as: the one place that says which manager a `systemd-run`,
/// `show`, `stop` or `reset-failed` addresses. The start, the identity-checked stop and the `ControlGroup` read-back all take it
/// as a parameter and none assumes the agent's own manager (item 1, 2 of the #211 round 1 list).
///
/// MARKED GUESS: the manager is addressed by `XDG_RUNTIME_DIR=/run/user/<uid>` in the environment of the call (`Environment`, set through `ProcessBuilder.environment()`), beside `--user`, because `systemctl --user` and
/// `systemd-run --user` find the manager's private socket there; for the agent's own uid this reaches the manager the bare call
/// reaches, so the production path does not change. [unverified on a host: another uid's socket is reachable by the agent only
/// when it may open it; `--machine=<uid>@.host` was the alternative and asks polkit]
public record UnitManager(String uid) {
    public UnitManager(String uid) {
        this.uid = Verify.ensure(uid, UnitManager::isUid, UnitError.NotAUid::notAUid).unwrap();
        Components.nonNull(this);
    }

    /// `<program> --user <arguments>`; it is addressed to this manager by [#environment], which the call runs under.
    List<String> command(String program, List<String> arguments) {
        return Stream.of(Stream.of(program, "--user"),
                         arguments.stream())
                     .flatMap(part -> part)
                     .toList();
    }

    /// The environment that addresses this manager: `XDG_RUNTIME_DIR`, set on the child by the runner (`ProcessBuilder.environment()`), never by a program in front of the command.
    Environment environment() {
        return Environment.added(Map.of("XDG_RUNTIME_DIR", "/run/user/" + uid));
    }

    static boolean isUid(String uid) {
        return ! uid.isEmpty()
               && uid.chars()
                     .allMatch(code -> code >= '0' && code <= '9');
    }
}
