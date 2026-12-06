package org.pragmatica.temper.v2.agent;

import java.util.List;
import java.util.Map;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.Environment;

/// A runner of a test that wraps another and must pass the environment of a call on: a lambda of two parameters, the argument vector and the environment (a call with none is under an added environment of no variables).
interface SeenEnvironment extends CommandRunner {
    Result<CommandOutput> call(List<String> argv, Environment environment);

    @Override
    default Result<CommandOutput> run(List<String> argv) {
        return call(argv, Environment.added(Map.of()));
    }

    @Override
    default Result<CommandOutput> run(List<String> argv, Environment environment) {
        return call(argv, environment);
    }
}
