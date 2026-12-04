package org.pragmatica.temper.v2.cli.github;

import java.util.List;

/// The state of the required checks at one sha (port of v1 RequiredChecks.judged). STUB (red commit): judges everything as none required.
public sealed interface RequiredChecks {
    record Green(int count) implements RequiredChecks {}

    /// Completed and not `success`: `name:conclusion` each. A stop, never a retry.
    record Red(List<String> failing) implements RequiredChecks {}

    record Pending(List<String> waiting) implements RequiredChecks {}

    /// No required check was read for the base: a NO (G6), since "every required check is green" would hold vacuously.
    record NoneRequired() implements RequiredChecks {}

    static RequiredChecks judged(List<String> required, List<CheckRun> runs) {
        return new NoneRequired();
    }
}
