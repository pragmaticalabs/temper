package org.pragmatica.temper.v2.protocol.spec;

import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import org.pragmatica.temper.v2.protocol.check.Components;


/// VR8's key: (repo, sha, normalised spec, agent version). Two submits dedup only when every part is equal; the spec's `exclusive`,
/// `net` and run deadline are parts of it (a PASSED under `--net host` answers no `--net isolated` submit).
public record DedupKey(String repo, String sha, String normalisedSpec, String agentVersion) {
    public DedupKey(String repo, String sha, String normalisedSpec, String agentVersion) {
        this.repo = repo;
        this.sha = sha;
        this.normalisedSpec = normalisedSpec;
        this.agentVersion = agentVersion;
        Components.nonNull(this);
    }

    static DedupKey dedupKey(Spec spec, String agentVersion) {
        return new DedupKey(spec.repo().toLowerCase(Locale.ROOT),
                            spec.sha(),
                            normalised(spec),
                            agentVersion);
    }

    private static String normalised(Spec spec) {
        return String.join("\n",
                           spec.kind().text(),
                           String.join(" ", spec.args()),
                           sortedDistinct(spec.tests()),
                           sortedDistinct(spec.its()),
                           spec.memGiB().map(String::valueOf).or("-"),
                           String.valueOf(spec.exclusive()),
                           spec.net().text(),
                           spec.runDeadlineSeconds().map(String::valueOf).or("-"));
    }

    private static String sortedDistinct(List<String> entries) {
        return String.join(",",
                           entries.stream().distinct().sorted().toList());
    }
}
