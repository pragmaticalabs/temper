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
/// | `timeout` | any | `timeout` |
/// | any other | `exited` | `exited(ExecMainStatus)` |
/// | any other | `killed` or `dumped` | `stopped(signal)` |
///
/// Design D:798-808 row 3 reads `timeout` with `killed`/`dumped`; ruling C-V211 widens it to every code: a process the deadline
/// killed is not "exited", even when it answered the SIGTERM with an exit code (a JVM exits 143 when `job.sh` execs it). The row
/// order is the order the table applies them: `oom-kill`, then `timeout`, then the code.
///
/// A unit that is not loaded is `lost(unit-vanished)`; so is a unit that failed before its main process ran (`ActiveState=failed`
/// and no main exit: it never produced a run to seal, MARKED GUESS: the closest reason the record has); a loaded unit whose main
/// process has not exited has no exit yet. The `Result` rows apply only to a main process that exited: `Result=timeout` with no
/// main exit (a start-phase timeout, the main never ran) is `lost(unit-vanished)` when the unit has failed and has no exit yet
/// otherwise, never `timeout`. A code or a signal the table has no row for is a failure, never a made-up exit. MARKED GUESS: `ExecMainCode` is read as `systemctl`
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
                                  : notExited(loaded);
        };
    }

    private static Result<Exit> notExited(Loaded loaded) {
        return loaded.activeState()
                     .equals("failed")
               ? success(Lost.lost(LostReason.UNIT_VANISHED))
               : UnitError.NotEnded.notEnded(loaded.unit()).result();
    }

    private static Result<Exit> table(Loaded loaded) {
        return switch (loaded.result()) {
            case "oom-kill" -> success(Oom.oom());
            case "timeout" -> success(Timeout.timeout());
            default -> byCode(loaded);
        };
    }

    private static Result<Exit> byCode(Loaded loaded) {
        return switch (loaded.execMainCode()) {
            case "exited", "1" -> success(Exited.exited(loaded.execMainStatus()));
            case "killed", "dumped", "2", "3" -> killed(loaded);
            default -> UnitError.Unknown.unknown("ExecMainCode " + loaded.execMainCode()).result();
        };
    }

    private static Result<Exit> killed(Loaded loaded) {
        return signal(loaded.execMainStatus()).flatMap(Stopped::stopped)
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
