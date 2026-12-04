package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;


/// The held start of a mutant's build (F5).
public sealed interface Gate {
    static List<String> argv(List<String> build) {
        return build;
    }

    record unused() implements Gate {}
}
