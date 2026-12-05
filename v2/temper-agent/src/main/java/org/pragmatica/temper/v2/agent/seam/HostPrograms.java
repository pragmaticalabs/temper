package org.pragmatica.temper.v2.agent.seam;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.HostError.Unreadable;


/// The programs of the `HostPath` table (`atq`), asked about and run by the table's path, so no caller computes a host path of its
/// own (`HostReadGateTest`, ACCESS). A program is never read as text: `present` is the three-way presence read, `run` starts it.
public sealed interface HostPrograms {
    /// Whether the program is there: `false` only when the host answers no such file or directory, a failure `Unreadable` for every
    /// other way the question ends (`HostFiles.present`).
    static Result<Boolean> present(HostFiles files, HostPath program) {
        return files.present(program.path());
    }

    /// Starts the program with no arguments. Any start failure is `Unreadable` naming the program, never an absence: no text of a
    /// start failure is read, because its wording is not a contract.
    static Result<CommandOutput> run(CommandRunner runner, HostPath program) {
        return runner.run(List.of(program.path()))
                     .mapError(cause -> Unreadable.unreadable(program.path(),
                                                              cause.message()));
    }

    record unused() implements HostPrograms {}
}
