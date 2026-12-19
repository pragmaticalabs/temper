package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Path;

import org.pragmatica.temper.v2.agent.unit.FindingsSource;


/// C-T492 invariant 3 (#492): the per-ticket boundary of the seal's findings read. RED STUB: the inner source unguarded; the guard lands with the fix.
public sealed interface GuardedFindingsSource {
    String ATTEMPTS = "findings-attempts";

    static FindingsSource guarded(FindingsSource inner, Path tickets) {
        return inner;
    }

    record unused() implements GuardedFindingsSource {}
}
