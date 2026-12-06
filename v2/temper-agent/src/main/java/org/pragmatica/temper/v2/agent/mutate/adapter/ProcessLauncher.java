package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.nio.file.Path;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.mutate.Held;
import org.pragmatica.temper.v2.agent.mutate.Launcher;
import org.pragmatica.temper.v2.protocol.check.Components;


/// Starts a build from the driver's own cgroup in `workspace`, its output appended to `log`, holding the stdin pipe (`Gate`): the
/// process is blocked on `read` until `release` writes its line, and `abort` ends it unreleased.
public record ProcessLauncher(Path workspace, Path log) implements Launcher {
    public ProcessLauncher(Path workspace, Path log) {
        this.workspace = workspace;
        this.log = log;
        Components.nonNull(this);
    }

    public static ProcessLauncher processLauncher(Path workspace, Path log) {
        return new ProcessLauncher(workspace, log);
    }

    @Override
    public Result<Held> launch(List<String> argv) {
        return HostAdapters.spawn(argv, workspace, log).map(Started::started);
    }

    record Started(Process process) implements Held {
        static Started started(Process process) {
            return new Started(process);
        }

        @Override
        public long pid() {
            return process.pid();
        }

        @Override
        public Result<Unit> release() {
            return Result.lift(Causes::fromThrowable,
                               () -> process.getOutputStream()
                                            .write('\n'))
                         .flatMap(_ -> Result.lift(Causes::fromThrowable,
                                                   () -> process.getOutputStream()
                                                                .close()));
        }

        @Override
        public Result<Unit> abort() {
            return Result.success(process)
                         .map(Process::destroyForcibly)
                         .map(_ -> Unit.unit());
        }

        @Override
        public Option<Integer> exitCode() {
            return process.isAlive()
                   ? Option.none()
                   : Option.some(process.exitValue());
        }
    }
}
