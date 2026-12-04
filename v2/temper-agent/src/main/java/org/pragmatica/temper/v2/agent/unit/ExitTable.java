package org.pragmatica.temper.v2.agent.unit;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.unit.UnitStatus.Loaded;
import org.pragmatica.temper.v2.agent.unit.UnitStatus.NotLoaded;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.Exit.Exited;
import org.pragmatica.temper.v2.protocol.record.Exit.Lost;
import org.pragmatica.temper.v2.protocol.record.Exit.Oom;
import org.pragmatica.temper.v2.protocol.record.Exit.Stopped;
import org.pragmatica.temper.v2.protocol.record.Exit.Timeout;
import org.pragmatica.temper.v2.protocol.record.LostReason;

import static org.pragmatica.lang.Result.success;


/// The exit rule of AD5 (D:798-808), one table, read from the unit's status and nothing else: never a file in the workspace
/// (FI11). `Result` alone is not the exit (a `RuntimeMaxSec` stop of a unit that already exited overwrites it), so the rows are:
///
/// | `Result` | `ExecMainCode` | exit |
/// |---|---|---|
/// | `oom-kill` | any | `oom` (it carries no scope) |
/// | any other | `exited` | `exited(ExecMainStatus)` |
/// | `timeout` | `killed` or `dumped` | `timeout` |
/// | any other | `killed` or `dumped` | `stopped(signal)` |
///
/// A unit that is not loaded is `lost(unit-vanished)`; a loaded unit whose main process has not exited has no exit yet; a code
/// or a signal the table has no row for is a failure, never a made-up exit. MARKED GUESS: `ExecMainCode` is read as `systemctl`
/// prints it, the siginfo number (1 exited, 2 killed, 3 dumped), and also as the word; the hosts do not confirm which yet.
public sealed interface ExitTable {
    /// Signal names by number, 1 first (Linux, the numbers on x86-64 and arm64).
    List<String> SIGNALS = List.of("SIGHUP",
                                   "SIGINT",
                                   "SIGQUIT",
                                   "SIGILL",
                                   "SIGTRAP",
                                   "SIGABRT",
                                   "SIGBUS",
                                   "SIGFPE",
                                   "SIGKILL",
                                   "SIGUSR1",
                                   "SIGSEGV",
                                   "SIGUSR2",
                                   "SIGPIPE",
                                   "SIGALRM",
                                   "SIGTERM",
                                   "SIGSTKFLT",
                                   "SIGCHLD",
                                   "SIGCONT",
                                   "SIGSTOP",
                                   "SIGTSTP",
                                   "SIGTTIN",
                                   "SIGTTOU",
                                   "SIGURG",
                                   "SIGXCPU",
                                   "SIGXFSZ",
                                   "SIGVTALRM",
                                   "SIGPROF",
                                   "SIGWINCH",
                                   "SIGIO",
                                   "SIGPWR",
                                   "SIGSYS");

    /// The exit of the unit the status describes.
    static Result<Exit> exit(UnitStatus status) {
        return switch (status) {
            case NotLoaded _ -> success(Lost.lost(LostReason.UNIT_VANISHED));
            case Loaded loaded -> loaded.execMainExit().isPresent()
                                  ? table(loaded)
                                  : UnitError.NotEnded.notEnded(loaded.unit()).result();
        };
    }

    private static Result<Exit> table(Loaded loaded) {
        return loaded.result()
                     .equals("oom-kill")
               ? success(Oom.oom())
               : byCode(loaded);
    }

    private static Result<Exit> byCode(Loaded loaded) {
        return switch (loaded.execMainCode()) {
            case "exited", "1" -> success(Exited.exited(loaded.execMainStatus()));
            case "killed", "dumped", "2", "3" -> killed(loaded);
            default -> UnitError.Unknown.unknown("ExecMainCode " + loaded.execMainCode()).result();
        };
    }

    private static Result<Exit> killed(Loaded loaded) {
        return loaded.result()
                     .equals("timeout")
               ? success(Timeout.timeout())
               : signal(loaded.execMainStatus()).flatMap(Stopped::stopped)
                       .map(stopped -> stopped);
    }

    private static Result<String> signal(int number) {
        return Option.option(number)
                     .filter(n -> n >= 1 && n <= SIGNALS.size())
                     .map(n -> SIGNALS.get(n - 1))
                     .toResult(UnitError.Unknown.unknown("signal " + number));
    }

    record unused() implements ExitTable {}
}
