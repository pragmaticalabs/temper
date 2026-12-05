package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Path;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.source.SourceError;
import org.pragmatica.temper.v2.agent.source.SourceFetch;


/// The workspace of one job from its source bundle.
public record SourceWorkspace(SourceFetch fetch, CommandRunner git, Path mirror) {
    public static SourceWorkspace sourceWorkspace(SourceFetch fetch, CommandRunner git, Path mirror) {
        return new SourceWorkspace(fetch, git, mirror);
    }

    public Result<Path> prepare(String bundleSha256, String headSha, Path workspace) {
        return SourceError.NotMade.notMade("prepare", "not implemented").result();
    }
}
