package org.pragmatica.temper.v2.cli.gate;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.Cli;
import org.pragmatica.temper.v2.cli.github.GitHub;
import org.pragmatica.temper.v2.cli.github.PullView;
import org.pragmatica.temper.v2.cli.github.RequiredChecks;


/// `temper gate <pr> <sha>`: reads GitHub and the controller, then GO (0) or NO (40, every reason); a read that fails is its own exit
/// code (21, or the controller's), never a GO and never a NO. The checks are read at the sha gated, never at the head the sha used to be.
/// The gate writes nothing.
public sealed interface GateCommand {
    int NO = 40;
    int UNREACHABLE = 21;

    /// What one gate read saw: the pull request as read, and what the gate makes of it.
    record Read(PullView pull, GateDecision decision) {
        static Read read(PullView pull, GateDecision decision) {
            return new Read(pull, decision);
        }
    }

    static Cli.Answer run(long pr, String sha, String base, GitHub github, Accepts accepts) {
        return read(pr, sha, base, github, accepts).fold(GateCommand::failed, read -> verdict(pr, sha, read.decision()));
    }

    static Result<Read> read(long pr, String sha, String base, GitHub github, Accepts accepts) {
        return github.pull(pr)
                     .flatMap(pull -> judged(pull, pr, sha, base, github, accepts));
    }

    private static Result<Read> judged(PullView pull,
                                       long pr,
                                       String sha,
                                       String base,
                                       GitHub github,
                                       Accepts accepts) {
        return checks(sha, base, github).flatMap(checks -> accepted(pull, checks, pr, sha, base, accepts));
    }

    private static Result<Read> accepted(PullView pull,
                                         RequiredChecks checks,
                                         long pr,
                                         String sha,
                                         String base,
                                         Accepts accepts) {
        return accepts.find(pr, sha)
                      .map(accept -> Read.read(pull,
                                               GateDecision.decide(pr, sha, accept, pull, base, checks)));
    }

    private static Result<RequiredChecks> checks(String sha, String base, GitHub github) {
        return github.requiredChecks(base)
                     .flatMap(required -> github.checkRuns(sha)
                                                .map(runs -> RequiredChecks.judged(required, runs)));
    }

    static Cli.Answer verdict(long pr, String sha, GateDecision decision) {
        return switch (decision) {
            case GateDecision.Go _ -> Cli.Answer.answer(0, "GO " + pr + " " + sha + "\n", "");
            case GateDecision.No no -> Cli.Answer.answer(NO,
                                                         "NO " + pr + " " + sha + " " + String.join(",", no.reasons()) + "\n",
                                                         "");
        };
    }

    /// A read that failed: the controller's own code, 21 for anything GitHub (or the machine) did.
    static Cli.Answer failed(Cause cause) {
        var code = cause instanceof AcceptsError error
                   ? error.exitCode()
                   : UNREACHABLE;

        return Cli.Answer.answer(code, "", "the gate could not read: " + cause.message() + "\n");
    }

    record unused() implements GateCommand {}
}
