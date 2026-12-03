package org.pragmatica.temper.v2.agent.drift;

import java.util.List;
import java.util.regex.Pattern;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostError.NotRun;
import org.pragmatica.temper.v2.agent.seam.HostError.Unreadable;

import static org.pragmatica.lang.Result.success;


/// IP's entry-point reads (D693-698). `crontab -l` prints the refusal text; the read matches the text, never the exit status
/// (it is non-zero both when it refuses and when there is no crontab). `atq` is absent or refuses.
sealed interface EntryPoints {
    Pattern NO_SUCH_FILE = Pattern.compile("\\berror[=:]\\s*2\\b");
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
                     .fold(EntryPoints::notStarted,
                           result -> success(refuses(result)));
    }

    /// Design-out (D695-698) on the three-way read (C-S2-HOSTREAD M2, C-S2-WP6-GAPS GAP-4): `atq` is absent only when the host
    /// answers no such file or directory (ENOENT, the JDK's errno 2); then it is the fence by absence, bigboy's own state, and the
    /// guarantee is that `atq` cannot list anything there, earned by the program not existing. A program that is there and cannot
    /// be started (errno 13, no permission to run it) is `Unreadable`, which fails the read (WP5 turns that into `H=0` plus its
    /// alarm), never the fence and never quiet. `CommandRunner` carries the failure as text, so the errno is read from the JDK's own spelling (`error=2,` up to JDK 21, `error: 2 (` from
    /// JDK 25; both match, `20` does not); `AtqStartFailureDriftUnitTest` pins that spelling against the real runner. A failure that is not a failure to
    /// start stays what it is.
    private static Result<List<String>> notStarted(Cause cause) {
        return cause instanceof NotRun notRun
               ? fenceOrUnreadable(notRun)
               : cause.result();
    }

    private static Result<List<String>> fenceOrUnreadable(NotRun notRun) {
        return NO_SUCH_FILE.matcher(notRun.reason()).find()
               ? success(List.of())
               : Unreadable.unreadable(notRun.command(),
                                       notRun.reason())
                           .result();
    }

    /// Marked guess (GAP-4): the design names no refusal text for `atq`; it refuses when it ran and exited non-zero (an empty
    /// queue exits 0).
    private static List<String> refuses(CommandOutput result) {
        return Differences.unless(result.exit() != 0, "atq is permitted for uid temper");
    }

    record unused() implements EntryPoints {}
}
