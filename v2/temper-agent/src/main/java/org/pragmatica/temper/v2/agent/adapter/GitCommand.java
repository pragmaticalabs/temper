package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.pragmatica.temper.v2.agent.seam.Environment;


/// The argument vector of one git call of the agent (C-V226-R1 item 4), and the environment it runs under: the one place that builds both. The environment is EXACTLY [#ENVIRONMENT], set on the child through
/// `ProcessBuilder.environment()` (`CommandRunner.run(argv, environment)`, C-S4H-GC-POM-2 item 2: no program such as `env` stands in front of git), so no inherited variable (`GIT_DIR`, `GIT_CONFIG_*`, `HOME`) reaches it; the
/// system and global config are off (`GIT_CONFIG_NOSYSTEM=1`, `GIT_CONFIG_GLOBAL=/dev/null`), the locale is `C` (git's text is read against its own wording), and every call carries the options that make a bundle's
/// content inert: no hooks, every object checked as it enters the mirror, no filesystem monitor. `PATH` is the standard locations of a host's `git`; the program itself is found by the agent's own `PATH`, as any child is.
public sealed interface GitCommand {
    /// The whole environment git sees.
    Environment ENVIRONMENT = Environment.only(Map.of("PATH",
                                                      "/usr/local/bin:/usr/bin:/bin",
                                                      "LC_ALL",
                                                      "C",
                                                      "GIT_CONFIG_NOSYSTEM",
                                                      "1",
                                                      "GIT_CONFIG_GLOBAL",
                                                      "/dev/null"));

    /// What stands between `git` and the call: the options every call carries. `gc.autoDetach=false` (temper#589): the cleanup that a fetch starts ends before the fetch does, inside
    /// the mirror's exclusion; detached, it met a worktree being added, and the `gc.log` it left stopped every cleanup for a day. The price is 17 to 19 s in one of about 50 fetches,
    /// and that a cleanup killed for its memory now ends the fetch, which `SourceWorkspace` then repeats without the cleanup.
    List<String> OPTIONS = List.of("-c",
                                   "core.hooksPath=/dev/null",
                                   "-c",
                                   "transfer.fsckObjects=true",
                                   "-c",
                                   "core.fsmonitor=false",
                                   "-c",
                                   "gc.autoDetach=false");

    /// `git -C <directory> <arguments>` under the pinned options; it runs under [#ENVIRONMENT].
    static List<String> gitCommand(Path directory, String... arguments) {
        var argv = new ArrayList<String>(List.of("git"));

        argv.addAll(OPTIONS);
        argv.addAll(List.of("-C", directory.toString()));
        argv.addAll(List.of(arguments));

        return List.copyOf(argv);
    }

    record unused() implements GitCommand {}
}
