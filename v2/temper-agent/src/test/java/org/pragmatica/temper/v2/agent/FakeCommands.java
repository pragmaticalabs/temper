package org.pragmatica.temper.v2.agent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostError;

/// A fake command seam: answers are scripted by the command line (the argv joined by spaces); a command that is not scripted
/// is a loud failure, never a quiet empty answer. Every call is recorded, in order.
final class FakeCommands implements CommandRunner {
    private final Map<String, CommandOutput> scripted = new HashMap<>();
    private final Set<String> absent = new HashSet<>();
    private final List<String> calls = new ArrayList<>();

    FakeCommands on(String line, int exit, String output) {
        scripted.put(line, CommandOutput.commandOutput(exit, output));
        absent.remove(line);
        return this;
    }

    /// The program cannot be started (it is not installed).
    FakeCommands absent(String line) {
        absent.add(line);
        scripted.remove(line);
        return this;
    }

    List<String> calls() {
        return List.copyOf(calls);
    }

    @Override
    public Result<CommandOutput> run(List<String> argv) {
        var line = String.join(" ", argv);

        calls.add(line);
        if (absent.contains(line)) {
            return HostError.NotRun.notRun(line, "No such file or directory").result();
        }
        var answer = scripted.get(line);

        return answer == null
               ? HostError.Malformed.malformed("fake command", "not scripted: " + line).result()
               : Result.success(answer);
    }
}
