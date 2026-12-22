package org.pragmatica.temper.v2.cli;

import java.util.List;

import org.pragmatica.temper.v2.cli.prove.ProofSources;


public sealed interface ProveVerb {
    static Cli.Answer run(List<String> args, ProofSources proofs) {
        return Cli.Answer.answer(99, "", "");
    }

    record unused() implements ProveVerb {}
}
