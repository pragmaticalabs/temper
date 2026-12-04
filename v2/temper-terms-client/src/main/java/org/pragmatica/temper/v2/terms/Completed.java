package org.pragmatica.temper.v2.terms;

import java.util.regex.Pattern;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.Verify;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.parse.Number.parseLong;


/// What one `temper-terms` run left behind: its exit code and standard output. The contract (r3 §1): exit 0 means stdout is
/// exactly `^[0-9]+\n$` (empty for `check`); every other outcome is a failure, never a partial or default value.
record Completed(String command, int exitCode, String output) {
    private static final Pattern ONE_INTEGER = Pattern.compile("[0-9]+\n");

    static Completed completed(String command, int exitCode, String output) {
        return new Completed(command, exitCode, output);
    }

    /// The one integer the command printed.
    Result<Long> integer() {
        return exited().flatMap(this::digits)
                     .flatMap(this::asLong);
    }

    /// The exit code alone: `check` prints nothing.
    Result<Unit> nothing() {
        return exited().flatMap(this::empty);
    }

    private Result<String> exited() {
        return exitCode == 0
               ? success(output)
               : TermsError.CommandFailed.commandFailed(command, exitCode).result();
    }

    private Result<String> digits(String text) {
        return Verify.ensure(text, Verify.Is::matches, ONE_INTEGER, this::unexpected).map(String::strip);
    }

    private Result<Unit> empty(String text) {
        return Verify.ensure(text, Verify.Is::empty, this::unexpected).mapToUnit();
    }

    private Result<Long> asLong(String digits) {
        return parseLong(digits).mapError(cause -> TermsError.OutOfRange.outOfRange(command, cause));
    }

    private Cause unexpected(String text) {
        return TermsError.BadOutput.badOutput(command, text);
    }
}
