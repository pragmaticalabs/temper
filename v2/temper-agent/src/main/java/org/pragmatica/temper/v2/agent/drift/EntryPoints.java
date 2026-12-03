package org.pragmatica.temper.v2.agent.drift;

import java.util.List;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostError.NotRun;

import static org.pragmatica.lang.Result.success;


/// IP's entry-point reads (D693-698). `crontab -l` prints the refusal text; the read matches the text, never the exit status
/// (it is non-zero both when it refuses and when there is no crontab). `atq` is absent or refuses.
sealed interface EntryPoints {
    String CRON_REFUSAL = "You (temper) are not allowed to use this program (crontab)";

    static Result<List<String>> differences(CommandRunner runner) {
        return Result.all(crontab(runner), atq(runner)).map(Differences::concat);
    }

    private static Result<List<String>> crontab(CommandRunner runner) {
        return runner.run(List.of("crontab", "-l"))
                     .map(result -> Differences.unless(result.output().contains(CRON_REFUSAL),
                                                       "crontab -l does not refuse uid temper"));
    }

    private static Result<List<String>> atq(CommandRunner runner) {
        return runner.run(List.of("atq"))
                     .fold(EntryPoints::absent,
                           result -> success(refuses(result)));
    }

    /// Design-out (D695-698): a program that cannot be started is the fence by absence, bigboy's own state; the guarantee is
    /// that `atq` cannot list anything there, earned by the program not existing. Any other failure to read stays a failure.
    private static Result<List<String>> absent(Cause cause) {
        return cause instanceof NotRun
               ? success(List.of())
               : cause.result();
    }

    /// Marked guess (GAP-4): the design names no refusal text for `atq`; it refuses when it ran and exited non-zero (an empty
    /// queue exits 0).
    private static List<String> refuses(CommandOutput result) {
        return Differences.unless(result.exit() != 0, "atq is permitted for uid temper");
    }

    record unused() implements EntryPoints {}
}
