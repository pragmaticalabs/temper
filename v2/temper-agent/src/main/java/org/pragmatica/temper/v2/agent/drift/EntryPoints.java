package org.pragmatica.temper.v2.agent.drift;

import java.util.List;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostError.Unreadable;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.pragmatica.lang.Result.success;


/// IP's entry-point reads (D693-698). `crontab -l` prints the refusal text; the read matches the text, never the exit status
/// (it is non-zero both when it refuses and when there is no crontab). `atq` is absent or refuses.
sealed interface EntryPoints {
    String CRON_REFUSAL = "You (temper) are not allowed to use this program (crontab)";

    static Result<List<String>> differences(HostFiles files, CommandRunner runner) {
        return Result.all(crontab(runner), atq(files, runner)).map(Differences::concat);
    }

    private static Result<List<String>> crontab(CommandRunner runner) {
        return runner.run(List.of("crontab", "-l"))
                     .map(result -> Differences.unless(result.output().contains(CRON_REFUSAL),
                                                       "crontab -l does not refuse uid temper"));
    }

    /// Design-out (D695-698) on the three-way read (C-S2-HOSTREAD M2, C-S2-WP6-GAPS GAP-4, lead's decision): `atq` is asked about
    /// first, by its absolute path (`HostPath.ATQ`), through `HostFiles.present`. Not there (the host answered no such file or
    /// directory) is the fence by absence, bigboy's own state: the guarantee is that `atq` cannot list anything there, earned by the
    /// program not existing, and it is never run. A path that cannot be examined fails the read as `Unreadable`. There, it is run, and
    /// any start failure is `Unreadable` too, never the fence: no text of a start failure is read, because its wording is not a
    /// contract. A file deleted between the question and the run fails closed.
    private static Result<List<String>> atq(HostFiles files, CommandRunner runner) {
        return files.present(HostPath.ATQ.path())
                    .flatMap(installed -> ifInstalled(installed, runner));
    }

    private static Result<List<String>> ifInstalled(boolean installed, CommandRunner runner) {
        return installed
               ? started(runner)
               : success(List.of());
    }

    private static Result<List<String>> started(CommandRunner runner) {
        return runner.run(List.of(HostPath.ATQ.path()))
                     .fold(EntryPoints::unstartable,
                           result -> success(refuses(result)));
    }

    private static Result<List<String>> unstartable(Cause cause) {
        return Unreadable.unreadable(HostPath.ATQ.path(),
                                     cause.message())
                         .result();
    }

    /// Marked guess (GAP-4): the design names no refusal text for `atq`; it refuses when it ran and exited non-zero (an empty
    /// queue exits 0).
    private static List<String> refuses(CommandOutput result) {
        return Differences.unless(result.exit() != 0, "atq is permitted for uid temper");
    }

    record unused() implements EntryPoints {}
}
