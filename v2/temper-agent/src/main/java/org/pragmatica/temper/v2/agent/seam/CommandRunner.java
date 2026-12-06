package org.pragmatica.temper.v2.agent.seam;

import java.util.List;

import org.pragmatica.lang.Result;


/// The command seam: the agent runs `systemctl`, `docker` and `journalctl` only through it, as an argument vector (never a
/// shell line). A command that ran and exited non-zero is a success carrying its exit; a command that could not be started
/// is a failure. The first consumer is WP2 (the window reads); WP1 builds the seam so those lanes share one.
public interface CommandRunner {
    Result<CommandOutput> run(List<String> argv);

    /// The same command under `environment` (`Environment`): the real runner sets it on the child through `ProcessBuilder.environment()`. A runner that runs nothing real (a script of a test) has no child to give it
    /// to and answers the argument vector alone, unless it reads the environment too.
    default Result<CommandOutput> run(List<String> argv, Environment environment) {
        return run(argv);
    }
}
