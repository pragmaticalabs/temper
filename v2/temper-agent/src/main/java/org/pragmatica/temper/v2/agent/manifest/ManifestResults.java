package org.pragmatica.temper.v2.agent.manifest;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.pragmatica.temper.v2.protocol.record.ManifestResult;

/// The record's manifest block: the classes the manifest expects (their report class names, G12) against the set
/// [ReportedSet] builds from the reports the run left.
public sealed interface ManifestResults {
    static ManifestResult manifestResult(Set<ManifestEntry> entries, List<ReportedClass> observed) {
        var expected = entries.stream()
                              .map(ManifestEntry::className)
                              .collect(Collectors.toSet());

        return ManifestResult.manifestResult(expected, ReportedSet.reported(expected, observed));
    }

    record unused() implements ManifestResults {}
}
