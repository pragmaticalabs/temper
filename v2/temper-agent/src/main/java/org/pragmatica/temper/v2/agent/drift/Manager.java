package org.pragmatica.temper.v2.agent.drift;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostError.Unreadable;
import org.pragmatica.temper.v2.agent.seam.HostText;

import static org.pragmatica.lang.Result.success;


/// The user manager `user@<T>.service`, named by uid T: its main pid, from which the drift reads its live groups and its
/// cgroup path (D676, D689).
sealed interface Manager {
    /// The main pid of `user@<uid>.service`. `0` is a manager that is not running: the agent is one of its units, so that is a
    /// host the read cannot describe, a failure.
    static Result<Long> pid(CommandRunner runner, long uid) {
        return Commands.succeeded(runner,
                                  List.of("systemctl",
                                          "show",
                                          "user@" + uid + ".service",
                                          "--property=MainPID",
                                          "--value"))
                       .flatMap(text -> HostText.number("MainPID", text))
                       .flatMap(Manager::running);
    }

    /// The read of one of the manager's `/proc/<pid>` files, with a file that is not there reported as the manager having exited, not as
    /// `Absent`: the manager's own restart (`user@<T>` restarting is what the live-groups test does) ends the pid mid-read, and that
    /// is a read that cannot be made, told apart from a file the host never had. Design-out of the one wrong reading: the failure stays
    /// a failure, only its kind and reason are the exit's. Pinned by `DriftNeverAbsentUnitTest`.
    static <T> Result<T> alive(long pid, Result<T> read) {
        return Absence.answered(read,
                                () -> Unreadable.unreadable("/proc/" + pid,
                                                            "the user manager (pid " + pid + ") exited during the read").result());
    }

    private static Result<Long> running(long pid) {
        return pid > 0
               ? success(pid)
               : HostError.Malformed.malformed("MainPID", "the user manager is not running").result();
    }

    record unused() implements Manager {}
}
