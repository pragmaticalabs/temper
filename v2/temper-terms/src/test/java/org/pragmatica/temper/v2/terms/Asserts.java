package org.pragmatica.temper.v2.terms;

import org.pragmatica.temper.v2.terms.TermsProgram.Outcome;

import static org.assertj.core.api.Assertions.assertThat;

final class Asserts {
    private Asserts() {}

    /// Exit 0 and stdout exactly ^[0-9]+\n$ (one integer, no suffix, no sign, no second number); `check` prints nothing.
    static void oneInteger(Outcome outcome, String command) {
        assertThat(outcome.exit()).as(command + " exit, stderr=" + outcome.stderr()).isZero();
        if (command.equals("check")) {
            assertThat(outcome.stdout()).as(command + " stdout").isEmpty();
        } else {
            assertThat(outcome.stdout()).as(command + " stdout").matches("[0-9]+\\n");
            assertThat(Long.parseLong(outcome.stdout().strip())).as(command + " fits int64").isNotNegative();
        }
    }

    /// A refusal: the given non-zero exit (82 or 83), nothing on stdout, and "temper-terms: refused <reason>: ..." on stderr.
    static void refused(Outcome outcome, int exit, String reason, String what) {
        assertThat(outcome.exit()).as(what + " exit, stderr=" + outcome.stderr()).isEqualTo(exit);
        assertThat(outcome.stdout()).as(what + " stdout is empty on a refusal").isEmpty();
        assertThat(outcome.stderr()).as(what + " stderr").startsWith("temper-terms: refused " + reason + ":");
    }
}
