package org.pragmatica.temper.v2.protocol.spec;

import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.check.Components;


/// VR8's key: (repo, sha, normalised spec, agent version). Two submits dedup only when every part is equal; every component of the
/// spec is a part of it (a PASSED under `--net host` answers no `--net isolated` submit; two mutate specs that differ only in
/// their mutant ids answer neither). The host pin is a part of it too (#493): a pinned check
/// answers only for its own host, so a PASSED on one host answers no submit pinned to another, nor an unpinned one, and an unpinned
/// PASSED answers no pinned one. The pin is not a `Spec` component, so it joins the normalised spec as its last field: the stored
/// key keeps its four-field shape, and a row stored before #493 has the old text, which no new key equals (one extra run, never a
/// wrong match).
public record DedupKey(String repo, String sha, String normalisedSpec, String agentVersion) {
    public DedupKey(String repo, String sha, String normalisedSpec, String agentVersion) {
        this.repo = repo;
        this.sha = sha;
        this.normalisedSpec = normalisedSpec;
        this.agentVersion = agentVersion;
        Components.nonNull(this);
    }

    static DedupKey dedupKey(Spec spec, String agentVersion, Option<String> pin) {
        return new DedupKey(spec.repo().toLowerCase(Locale.ROOT),
                            spec.sha(),
                            normalised(spec) + pinned(pin),
                            agentVersion);
    }

    /// One derivation over every component of the spec: the record pattern lists all of them, so a component added to `Spec`
    /// does not compile here until the key reads it (`repo` and `sha` are the key's own parts). The lists that are sets
    /// (`tests`, `its`, `mutantIds`, and the modules of `bootstrap`, #379, whose absence is the atom `-`) are keyed sorted and distinct; `args` keeps the caller's order. `repeat`, `fresh` and
    /// `mutantIds` are read too, though `Spec.dedupKey` gates them out today: the gate is a rule about who may dedup, and
    /// the key must still tell any two specs apart.
    /// The encoding is injective (C-S11-FINAL): every part is an atom, its length then `:` then its text, and a list is its
    /// count then its atoms, so no text, whatever characters it holds, can read as a boundary. Fixed arity then makes the
    /// concatenation of the fields unambiguous. An absent number is the atom `-`, which no number's text equals.
    private static String normalised(Spec spec) {
        return switch (spec) {
            case Spec(_, _, var kind, var args, var tests, var its, var memGiB, var repeat, var fresh, var mutantIds, var exclusive, var net, var runDeadlineSeconds, var bootstrap) -> String.join("",
                                                                                                                                                                                                    atom(kind.text()),
                                                                                                                                                                                                    list(args),
                                                                                                                                                                                                    set(tests),
                                                                                                                                                                                                    set(its),
                                                                                                                                                                                                    atom(memGiB.map(String::valueOf).or("-")),
                                                                                                                                                                                                    atom(String.valueOf(repeat)),
                                                                                                                                                                                                    atom(String.valueOf(fresh)),
                                                                                                                                                                                                    set(mutantIds),
                                                                                                                                                                                                    atom(String.valueOf(exclusive)),
                                                                                                                                                                                                    atom(net.text()),
                                                                                                                                                                                                    atom(runDeadlineSeconds.map(String::valueOf).or("-")),
                                                                                                                                                                                                    atom(bootstrap.map(DedupKey::set).or("-")));
        };
    }

    /// The last field: `n` for no pin, `p` then the host's atom for a pin, so no host name can read as the absence.
    private static String pinned(Option<String> pin) {
        return pin.map(host -> "p" + atom(host))
                  .or("n");
    }

    private static String atom(String text) {
        return text.length() + ":" + text;
    }

    private static String list(List<String> entries) {
        return atom(String.valueOf(entries.size())) + entries.stream()
                                                             .map(DedupKey::atom)
                                                             .collect(Collectors.joining());
    }

    private static String set(List<String> entries) {
        return list(entries.stream().distinct().sorted().toList());
    }
}
