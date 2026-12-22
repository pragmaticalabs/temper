package org.pragmatica.temper.v2.cli.prove.adapter;

import java.time.Duration;

import org.pragmatica.temper.v2.cli.Refusal;
import org.pragmatica.temper.v2.cli.prove.ProofSources;
import org.pragmatica.temper.v2.cli.prove.Proving;


public sealed interface ProveSources {
    static ProofSources proveSources(Duration splitterLimit) {
        return (directory, base, head) -> Refusal.usage("not implemented").<Proving> result();
    }

    record unused() implements ProveSources {}
}
