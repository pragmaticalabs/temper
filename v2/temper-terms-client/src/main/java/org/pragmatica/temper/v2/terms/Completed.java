package org.pragmatica.temper.v2.terms;

import java.util.regex.Pattern;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.Verify;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.parse.Number.parseLong;


/// What one `temper-terms` run left behind: its exit code and standard output. The contract (r3 §1 as extended by C-WP9-TERMS):
/// exit 0 means stdout is exactly `^[0-9]+\n$` (empty for `check`, `^[0-9a-f]{64}\n$` for `sha256`); every other outcome is a failure, never a partial or default value (`get overlap` alone may also exit 84 with nothing printed: the optional term is absent).
record Completed(String command, int exitCode, String output) {
    private static final Pattern ONE_INTEGER = Pattern.compile("[0-9]+\n");
    /// `temper-terms`' exit code for an optional term the file does not carry (not a refusal of the file).
    private static final int ABSENT_OPTIONAL = 84;
    private static final Pattern ONE_DIGEST = Pattern.compile("[0-9a-f]{64}\n");

    static Completed completed(String command, int exitCode, String output) {
        return new Completed(command, exitCode, output);
    }

    /// The one integer the command printed.
    Result<Long> integer() {
        return exited().flatMap(this::digits)
                     .flatMap(this::asLong);
    }

    /// The one integer the command printed, or `none` for exit 84 with nothing printed (`temper-terms get overlap` on a file with
    /// no such block: the one optional term). Exit 84 with anything printed is still a failure.
    Result<Option<Long>> optionalInteger() {
        return exitCode == ABSENT_OPTIONAL
               ? empty(output).map(_ -> Option.<Long> none())
               : integer().map(Option::some);
    }

    /// The one sha-256 the command printed (C-WP9-TERMS): 64 lowercase hex characters and a newline.
    Result<Sha256> digest() {
        return exited().flatMap(this::hex)
                     .flatMap(Sha256::sha256);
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

    private Result<String> hex(String text) {
        return Verify.ensure(text, Verify.Is::matches, ONE_DIGEST, this::unexpected).map(String::strip);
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
