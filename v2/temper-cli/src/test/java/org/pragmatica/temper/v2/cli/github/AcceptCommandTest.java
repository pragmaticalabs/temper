package org.pragmatica.temper.v2.cli.github;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.gate.AcceptCommand;
import org.pragmatica.temper.v2.cli.gate.AcceptsError;
import org.pragmatica.temper.v2.protocol.accept.AcceptAnswer;
import org.pragmatica.temper.v2.protocol.accept.AcceptAnswer.Outcome;
import org.pragmatica.temper.v2.protocol.accept.AcceptVerdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.github.GhWorld.H1;
import static org.pragmatica.temper.v2.cli.github.Gates.PR;
import static org.pragmatica.temper.v2.cli.github.Gates.row;

/// `temper accept`: written and exists are 0; a conflict is 12 and names the stored verdict (the first verdict at a head is final, G2); a bad
/// key is usage (30) and posts nothing; the controller's failures keep their own codes.
class AcceptCommandTest {
    private static Result<AcceptAnswer> answered(Outcome outcome, AcceptVerdict stored) {
        return Result.success(AcceptAnswer.acceptAnswer(outcome, row(PR, H1, stored)));
    }

    @Test
    void written_and_exists_are0() {
        for (var outcome : new Outcome[] {Outcome.WRITTEN, Outcome.EXISTS}) {
            var accepts = FixedAccepts.posting(answered(outcome, AcceptVerdict.ACCEPT));

            var answer = AcceptCommand.run(PR, H1, AcceptVerdict.ACCEPT, "reviewer", "reports/r.md", accepts);

            assertThat(answer.code()).isEqualTo(0);
            assertThat(accepts.posted).hasSize(1);
            assertThat(accepts.posted.getFirst().sha()).isEqualTo(H1);
        }
    }

    @Test
    void aConflict_is12_andNamesTheStoredVerdict() {
        var accepts = FixedAccepts.posting(answered(Outcome.CONFLICT, AcceptVerdict.REJECT));

        var answer = AcceptCommand.run(PR, H1, AcceptVerdict.ACCEPT, "reviewer", "reports/r.md", accepts);

        assertThat(answer.code()).isEqualTo(12);
        assertThat(answer.out() + answer.err()).contains("reject");
    }

    @Test
    void anAbbreviatedSha_isUsage30_andNothingIsPosted() {
        var accepts = FixedAccepts.posting(answered(Outcome.WRITTEN, AcceptVerdict.ACCEPT));

        var answer = AcceptCommand.run(PR, "abc123", AcceptVerdict.ACCEPT, "reviewer", "reports/r.md", accepts);

        assertThat(answer.code()).isEqualTo(30);
        assertThat(accepts.posted).isEmpty();
    }

    @Test
    void theControllersFailures_keepTheirCodes() {
        var unreachable = AcceptCommand.run(PR, H1, AcceptVerdict.ACCEPT, "r", "p", FixedAccepts.posting(AcceptsError.Unreachable.unreachable("down").result()));
        var auth = AcceptCommand.run(PR, H1, AcceptVerdict.ACCEPT, "r", "p", FixedAccepts.posting(AcceptsError.Auth.auth("403").result()));

        assertThat(unreachable.code()).isEqualTo(21);
        assertThat(auth.code()).isEqualTo(31);
    }
}
