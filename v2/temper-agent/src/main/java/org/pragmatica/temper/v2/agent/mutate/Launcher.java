package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;

import org.pragmatica.lang.Result;


/// Starts a process from the driver's own cgroup with a stdin pipe the driver holds. The production adapter (WP3) is a
/// `ProcessBuilder`; a test passes a kernel model.
public interface Launcher {
    Result<Held> launch(List<String> argv);
}
