package org.pragmatica.temper.v2.cli.gate;

import org.pragmatica.temper.v2.cli.Cli;
import org.pragmatica.temper.v2.protocol.accept.AcceptVerdict;


/// `temper accept <pr> <sha> ACCEPT|REJECT --by --report`: posts the verdict; the first verdict at a head is final (G2). STUB (S7 WP3 red).
public sealed interface AcceptCommand {
    static Cli.Answer run(long pr, String sha, AcceptVerdict verdict, String by, String report, Accepts accepts) {
        return Cli.Answer.answer(1, "", "not implemented\n");
    }

    record unused() implements AcceptCommand {}
}
