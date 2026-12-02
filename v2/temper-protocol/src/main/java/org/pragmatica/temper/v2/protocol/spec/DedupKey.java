package org.pragmatica.temper.v2.protocol.spec;

import java.util.List;
import java.util.stream.Stream;

/// VR8's key: (repo, sha, normalised spec, agent version). Two submits dedup only when every part is equal.
public record DedupKey(String repo, String sha, String normalisedSpec, String agentVersion) {
    static DedupKey dedupKey(Spec spec, String agentVersion) {
        return new DedupKey(spec.repo(), spec.sha(), normalised(spec), agentVersion);
    }

    private static String normalised(Spec spec) {
        return String.join("\n",
                           spec.kind()
                               .text(),
                           String.join(" ",
                                       spec.args()),
                           sortedDistinct(spec.tests()),
                           sortedDistinct(spec.its()),
                           spec.memGiB()
                               .map(String::valueOf)
                               .or("-"));
    }

    private static String sortedDistinct(List<String> entries) {
        return String.join(",",
                           entries.stream()
                                  .distinct()
                                  .sorted()
                                  .toList());
    }
}
