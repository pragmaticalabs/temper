package org.pragmatica.temper.v2.cli.prove;

import org.pragmatica.temper.v2.cli.Refusal;


sealed interface Refusals {
    static Refusal shards(String module, String what) {
        return Refusal.usage(module + ": " + what);
    }

    record unused() implements Refusals {}
}
