package org.pragmatica.temper.v2.agent;

import java.util.ArrayList;
import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.Environment;

/// A scripted host that matches its commands as text lines: the environment of a call (C-S4H-GC-POM-2 item 2: set through `ProcessBuilder.environment()` in production, never by a program in front of the command)
/// is shown to it as the `env K=V` (or `env -i K=V`) words a shell would have used, so a test names the manager a line addresses without the production code writing `env` anywhere.
interface RendersEnvironment extends CommandRunner {
    @Override
    default Result<CommandOutput> run(List<String> argv, Environment environment) {
        return run(shown(argv, environment));
    }

    static List<String> shown(List<String> argv, Environment environment) {
        var line = new ArrayList<String>();

        if (environment.exact() || !environment.variables().isEmpty()) {
            line.add("env");
        }
        if (environment.exact()) {
            line.add("-i");
        }
        environment.variables().forEach((name, value) -> line.add(name + "=" + value));
        line.addAll(argv);
        return List.copyOf(line);
    }
}
