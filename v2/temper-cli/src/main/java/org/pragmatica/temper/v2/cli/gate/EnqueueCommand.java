package org.pragmatica.temper.v2.cli.gate;

import org.pragmatica.temper.v2.cli.Cli;
import org.pragmatica.temper.v2.cli.github.GitHub;


/// `temper enqueue <pr> <sha>`: the gate's reads, and only after a GO the ready (a draft) and the enqueue pinned to the ARGUMENT sha.
/// STUB (S7 WP3 red).
public sealed interface EnqueueCommand {
    static Cli.Answer run(long pr, String sha, String base, GitHub github, Accepts accepts) {
        return Cli.Answer.answer(1, "", "not implemented\n");
    }

    record unused() implements EnqueueCommand {}
}
