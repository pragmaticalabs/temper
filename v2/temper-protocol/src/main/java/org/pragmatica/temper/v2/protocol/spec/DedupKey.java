package org.pragmatica.temper.v2.protocol.spec;

import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import org.pragmatica.temper.v2.protocol.check.Components;


/// VR8's key: (repo, sha, normalised spec, agent version). Two submits dedup only when every part is equal; every component of the
/// spec is a part of it (a PASSED under `--net host` answers no `--net isolated` submit; two mutate specs that differ only in
/// their mutant ids answer neither).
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

    /// One derivation over every component of the spec: the record pattern lists all of them, so a component added to `Spec`
    /// does not compile here until the key reads it (`repo` and `sha` are the key's own parts). The lists that are sets
    /// (`tests`, `its`, `mutantIds`) are keyed sorted and distinct; `args` keeps the caller's order. `repeat`, `fresh` and
    /// `mutantIds` are read too, though `Spec.dedupKey` gates them out today: the gate is a rule about who may dedup, and
    /// the key must still tell any two specs apart.
    private static String normalised(Spec spec) {
        return switch (spec) {
            case Spec(_, _, var kind, var args, var tests, var its, var memGiB, var repeat, var fresh, var mutantIds, var exclusive, var net, var runDeadlineSeconds) -> String.join("\n",
                                                                                                                                                                                     kind.text(),
                                                                                                                                                                                     String.join(" ",
                                                                                                                                                                                                 args),
                                                                                                                                                                                     sortedDistinct(tests),
                                                                                                                                                                                     sortedDistinct(its),
                                                                                                                                                                                     memGiB.map(String::valueOf).or("-"),
                                                                                                                                                                                     String.valueOf(repeat),
                                                                                                                                                                                     String.valueOf(fresh),
                                                                                                                                                                                     sortedDistinct(mutantIds),
                                                                                                                                                                                     String.valueOf(exclusive),
                                                                                                                                                                                     net.text(),
                                                                                                                                                                                     runDeadlineSeconds.map(String::valueOf).or("-"));
        };
    }

    private static String sortedDistinct(List<String> entries) {
        return String.join(",",
                           entries.stream().distinct().sorted().toList());
    }
}
