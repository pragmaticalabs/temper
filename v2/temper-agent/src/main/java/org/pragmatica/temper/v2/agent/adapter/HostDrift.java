package org.pragmatica.temper.v2.agent.adapter;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.drift.Drift;
import org.pragmatica.temper.v2.agent.drift.DriftReading;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostTree;
import org.pragmatica.temper.v2.protocol.check.Components;


/// The production drift source (S-START): `Drift.read` over the host's files, its directory tree and its command runner, compared with
/// the terms read now (D675-703). Read at every poll, so a host that drifts between two polls is seen at the next one.
public record HostDrift(HostFiles files, HostTree tree, CommandRunner runner, DriftTermsSource terms) implements DriftSource {
    public HostDrift(HostFiles files, HostTree tree, CommandRunner runner, DriftTermsSource terms) {
        this.files = files;
        this.tree = tree;
        this.runner = runner;
        this.terms = terms;
        Components.nonNull(this);
    }

    public static HostDrift hostDrift(HostFiles files, HostTree tree, CommandRunner runner, DriftTermsSource terms) {
        return new HostDrift(files, tree, runner, terms);
    }

    @Override
    public Result<DriftReading> read() {
        return terms.drift()
                    .flatMap(read -> Drift.read(files, tree, runner, read, DockerRoot.PATH));
    }
}
