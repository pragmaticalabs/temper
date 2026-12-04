package org.pragmatica.temper.v2.cli.github;

import org.pragmatica.lang.Cause;


/// Why a GitHub call gave no answer. The four are told apart so a caller never reads a failure as "nothing there".
public sealed interface GitHubError extends Cause {
    /// `gh` ran and exited non-zero; `detail` is its stderr.
    record CallFailed(String call, int exitCode, String detail, String message) implements GitHubError {
        public static CallFailed callFailed(String call, int exitCode, String detail) {
            return new CallFailed(call, exitCode, detail, "gh " + call + " exited " + exitCode + ": " + detail);
        }
    }

    /// `gh` did not finish within its deadline and was killed.
    record TimedOut(String call, long seconds, String message) implements GitHubError {
        public static TimedOut timedOut(String call, long seconds) {
            return new TimedOut(call, seconds, "gh " + call + " did not finish within " + seconds + " s");
        }
    }

    /// `gh` could not be started (not on the PATH, not executable).
    record NotRunnable(String call, String detail, String message) implements GitHubError {
        public static NotRunnable notRunnable(String call, String detail) {
            return new NotRunnable(call, detail, "gh " + call + " could not be started: " + detail);
        }
    }

    /// `gh` answered, but not with the JSON shape this CLI reads.
    record Unreadable(String call, String detail, String message) implements GitHubError {
        public static Unreadable unreadable(String call, String detail) {
            return new Unreadable(call, detail, "gh " + call + " answered something unreadable: " + detail);
        }
    }
}
