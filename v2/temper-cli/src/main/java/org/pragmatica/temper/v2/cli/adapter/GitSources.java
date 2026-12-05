package org.pragmatica.temper.v2.cli.adapter;

import org.pragmatica.temper.v2.cli.Refusal;
import org.pragmatica.temper.v2.cli.Sources;


/// The bundle of a working directory's `<base>..HEAD`, made by the `git` on the path.
public sealed interface GitSources {
    Sources GIT = (directory, base) -> Refusal.usage("git bundle is not implemented").result();

    record unused() implements GitSources {}
}
