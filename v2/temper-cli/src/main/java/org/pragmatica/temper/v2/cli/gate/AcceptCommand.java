package org.pragmatica.temper.v2.cli.gate;

import org.pragmatica.temper.v2.cli.Cli;
import org.pragmatica.temper.v2.protocol.accept.AcceptAnswer;
import org.pragmatica.temper.v2.protocol.accept.AcceptPost;
import org.pragmatica.temper.v2.protocol.accept.AcceptVerdict;


/// `temper accept <pr> <sha> ACCEPT|REJECT --by --report`: posts the verdict. Written and exists are 0; a conflict is 12 and names the stored
/// verdict, because the first verdict at a head is final (G2, MARKED GUESS: the code 12 is shared with the import's refusals, G9). A key that
/// is no key is usage (30) and posts nothing.
public sealed interface AcceptCommand {
    int CONFLICT = 12;
    int USAGE = 30;

    static Cli.Answer run(long pr, String sha, AcceptVerdict verdict, String by, String report, Accepts accepts) {
        return AcceptPost.acceptPost(pr, sha, verdict, by, report).fold(cause -> Cli.Answer.answer(USAGE,
                                                                                                   "",
                                                                                                   "usage: " + cause.message()
                                                                                                  + "\n"),
                                                                        post -> accepts.post(post)
                                                                                       .fold(GateCommand::failed,
                                                                                             AcceptCommand::answered));
    }

    private static Cli.Answer answered(AcceptAnswer answer) {
        var stored = answer.accept();
        var key = stored.pr() + " " + stored.sha() + " " + stored.verdict().text();

        return switch (answer.outcome()) {
            case WRITTEN -> Cli.Answer.answer(0, "RECORDED " + key + "\n", "");
            case EXISTS -> Cli.Answer.answer(0, "ALREADY " + key + "\n", "");
            case CONFLICT -> Cli.Answer.answer(CONFLICT, "", "CONFLICT the stored verdict stays: " + key + "\n");
        };
    }

    record unused() implements AcceptCommand {}
}
