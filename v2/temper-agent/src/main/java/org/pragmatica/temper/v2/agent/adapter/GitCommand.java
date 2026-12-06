package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;


/// The argument vector of one git call of the agent (C-V226-R1 item 4): the one place that builds the environment git runs under. The
/// command runs under `env -i`, so no inherited variable (`GIT_DIR`, `GIT_CONFIG_*`, `HOME`) reaches it; the system and global config
/// are off (`GIT_CONFIG_NOSYSTEM=1`, `GIT_CONFIG_GLOBAL=/dev/null`), the locale is `C` (git's text is read against its own wording), and
/// every call carries the options that make a bundle's content inert: no hooks, every object checked as it enters the mirror, no
/// filesystem monitor.
public sealed interface GitCommand {
    /// What stands before `git`: the whole environment git sees. `PATH` is the standard locations of a host's `git`.
    List<String> ENVIRONMENT = List.of("env",
                                       "-i",
                                       "PATH=/usr/local/bin:/usr/bin:/bin",
                                       "LC_ALL=C",
                                       "GIT_CONFIG_NOSYSTEM=1",
                                       "GIT_CONFIG_GLOBAL=/dev/null");

    /// What stands between `git` and the call: the options every call carries.
    List<String> OPTIONS = List.of("-c",
                                   "core.hooksPath=/dev/null",
                                   "-c",
                                   "transfer.fsckObjects=true",
                                   "-c",
                                   "core.fsmonitor=false");

    /// `git -C <directory> <arguments>` under the pinned environment and options.
    static List<String> gitCommand(Path directory, String... arguments) {
        var argv = new ArrayList<String>(ENVIRONMENT);

        argv.add("git");
        argv.addAll(OPTIONS);
        argv.addAll(List.of("-C", directory.toString()));
        argv.addAll(List.of(arguments));

        return List.copyOf(argv);
    }

    record unused() implements GitCommand {}
}
