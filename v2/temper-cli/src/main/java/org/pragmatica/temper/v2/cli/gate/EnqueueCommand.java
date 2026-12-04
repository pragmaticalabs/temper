package org.pragmatica.temper.v2.cli.gate;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.Cli;
import org.pragmatica.temper.v2.cli.github.GitHub;
import org.pragmatica.temper.v2.cli.github.GitHubError;
import org.pragmatica.temper.v2.cli.github.PullView;


/// `temper enqueue <pr> <sha>`: the gate's reads, and only after a GO the ready (a draft, G5) and the enqueue pinned to the ARGUMENT sha. A
/// push after the last read is refused by GitHub itself (`expectedHeadOid`): that is exit 40 and nothing is queued. A NO writes nothing.
public sealed interface EnqueueCommand {
    static Cli.Answer run(long pr, String sha, String base, GitHub github, Accepts accepts) {
        return GateCommand.read(pr, sha, base, github, accepts).fold(GateCommand::failed,
                                                                     read -> switch (read.decision()) {
                                                                         case GateDecision.Go _ -> ready(read.pull(),
                                                                                                         github).fold(GateCommand::failed,
                                                                                                                      _ -> enqueue(pr,
                                                                                                                                   sha,
                                                                                                                                   read.pull(),
                                                                                                                                   github));
                                                                         case GateDecision.No _ -> GateCommand.verdict(pr,
                                                                                                                       sha,
                                                                                                                       read.decision());
                                                                     });
    }

    private static Result<Unit> ready(PullView pull, GitHub github) {
        return pull.draft()
               ? github.ready(pull.nodeId())
               : Result.success(Unit.unit());
    }

    private static Cli.Answer enqueue(long pr, String sha, PullView pull, GitHub github) {
        return github.enqueue(pull.nodeId(),
                              sha)
                     .fold(EnqueueCommand::refused,
                           _ -> Cli.Answer.answer(0, "QUEUED " + pr + " " + sha + "\n", ""));
    }

    /// GitHub reached and said no (the head moved since the last read): a NO. Anything else is a call that did not happen.
    private static Cli.Answer refused(Cause cause) {
        return cause instanceof GitHubError.CallFailed
               ? Cli.Answer.answer(GateCommand.NO, "", "enqueue refused: " + cause.message() + "\n")
               : GateCommand.failed(cause);
    }

    record unused() implements EnqueueCommand {}
}
