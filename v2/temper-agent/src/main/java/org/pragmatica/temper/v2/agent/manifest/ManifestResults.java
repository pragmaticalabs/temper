package org.pragmatica.temper.v2.agent.manifest;

import java.util.List;
import java.util.Set;

import org.pragmatica.temper.v2.protocol.record.ManifestResult;

/// STUB (red commit): the record's manifest with nothing reported.
public sealed interface ManifestResults {
    static ManifestResult manifestResult(Set<ManifestEntry> entries, List<ReportedClass> observed) {
        return ManifestResult.manifestResult(Set.of(), Set.of());
    }

    record unused() implements ManifestResults {}
}
