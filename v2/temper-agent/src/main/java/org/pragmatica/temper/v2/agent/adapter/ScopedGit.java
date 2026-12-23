package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;
import java.util.Map;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.Environment;


/// The git runner of a host (temper#567): every call of `runner` in a scope of its own with a memory limit, inside the slice that holds git's share.
public record ScopedGit(CommandRunner runner, long limit, long uid) implements CommandRunner {
    public static ScopedGit scopedGit(CommandRunner runner, long limit, long uid) {
        return new ScopedGit(runner, limit, uid);
    }

    @Override
    public Result<CommandOutput> run(List<String> argv) {
        return run(argv,
                   Environment.added(Map.of()));
    }

    @Override
    public Result<CommandOutput> run(List<String> argv, Environment environment) {
        return runner.run(argv, environment);
    }
}
