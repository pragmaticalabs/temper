package org.pragmatica.temper.v2.cli.adapter;

import java.time.Instant;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.cli.wait.Parent;
import org.pragmatica.temper.v2.cli.wait.ParentSource;


/// The production `ParentSource` (D:1397): the parent of this JVM as `ProcessHandle` reports it now, its pid and its
/// `startInstant`, so a recycled pid reads as another parent. The shim `exec`s, so the parent is the caller. When the OS hides
/// the parent's start instant, the pid stands alone with the epoch as its instant (MARKED GUESS: a hidden start only
/// weakens the pid-reuse check, it must not end every wait as orphaned).
public enum ProcessParents implements ParentSource {
    CURRENT;
    @Override
    public Option<Parent> parent() {
        return Option.from(ProcessHandle.current().parent()).map(ProcessParents::parentOf);
    }
    private static Parent parentOf(ProcessHandle handle) {
        return Parent.parent(handle.pid(),
                             handle.info().startInstant().orElse(Instant.EPOCH));
    }
}
