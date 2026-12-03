package org.pragmatica.temper.v2.agent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostError;

/// A fake command seam: answers are scripted by the command line (the argv joined by spaces); a command that is not scripted
/// is a loud failure, never a quiet empty answer. Every call is recorded, in order.
final class FakeCommands implements CommandRunner {
    private final Map<String, CommandOutput> scripted = new HashMap<>();
    private final Map<String, String> notStarted = new HashMap<>();
    private final Map<String, Supplier<Result<CommandOutput>>> delegated = new HashMap<>();
    private final List<String> calls = new ArrayList<>();

    FakeCommands on(String line, int exit, String output) {
        scripted.put(line, CommandOutput.commandOutput(exit, output));
        notStarted.remove(line);
        delegated.remove(line);
        return this;
    }

    /// The program is not installed: the start fails as the JDK spells ENOENT (`error: 2`), which is the one failure that reads as absent.
    FakeCommands absent(String line) {
        return notStarted(line, "Exec failed, error: 2 (No such file or directory)");
    }

    /// The program is there but cannot be started (no permission to run it): the JDK's `error: 13`, which is never "absent".
    FakeCommands unreadable(String line) {
        return notStarted(line, "Exec failed, error: 13 (Permission denied)");
    }

    /// The line is answered by the real runner started with another argument vector (a script of the test's own).
    FakeCommands via(String line, CommandRunner real, List<String> argv) {
        delegated.put(line, () -> real.run(argv));
        scripted.remove(line);
        notStarted.remove(line);
        return this;
    }

    /// The program cannot be started and the JDK says so with the given errno text (`Exec failed, error: 20 (Not a directory)`).
    FakeCommands notStarted(String line, String errno) {
        notStarted.put(line, "java.io.IOException: Cannot run program \"" + line + "\": " + errno);
        scripted.remove(line);
        delegated.remove(line);
        return this;
    }

    List<String> calls() {
        return List.copyOf(calls);
    }

    @Override
    public Result<CommandOutput> run(List<String> argv) {
        var line = String.join(" ", argv);

        calls.add(line);
        if (delegated.containsKey(line)) {
            return delegated.get(line).get();
        }
        if (notStarted.containsKey(line)) {
            return HostError.NotRun.notRun(line, notStarted.get(line)).result();
        }
        var answer = scripted.get(line);

        return answer == null
               ? HostError.Malformed.malformed("fake command", "not scripted: " + line).result()
               : Result.success(answer);
    }
}
