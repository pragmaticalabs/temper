package org.pragmatica.temper.v2.agent.mutate;

import java.util.ArrayList;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;

/// The driver's process start over the kernel model. A script that opens with `read` blocks until released and only then runs
/// the build; anything else runs the build the moment it starts. The build's first act is to fork (a test child that forks at
/// once), recorded in `forked` so a test reads where every descendant was born.
final class ModelLauncher implements Launcher {
    final RecordingCgroupFs fs;
    final long driver;
    final List<Long> forked = new ArrayList<>();
    int launched;
    boolean released;
    boolean aborted;
    private boolean dying;
    private boolean failingRelease;
    private boolean failingAbort;

    ModelLauncher(RecordingCgroupFs fs, long driver) {
        this.fs = fs;
        this.driver = driver;
    }

    ModelLauncher dyingBeforeTheMove() {
        dying = true;
        return this;
    }

    ModelLauncher failingRelease() {
        failingRelease = true;
        return this;
    }

    ModelLauncher failingAbort() {
        failingAbort = true;
        return this;
    }

    @Override
    public Result<Held> launch(List<String> argv) {
        launched++;
        var pid = fs.fork(driver);
        var held = argv.size() > 2 && argv.get(0).equals("sh") && argv.get(1).equals("-c") && argv.get(2).startsWith("read ");

        if (!held) {
            forked.add(fs.fork(pid));
        }

        if (dying) {
            fs.exit(pid);
        }

        return Result.success(new Process(pid));
    }

    private final class Process implements Held {
        private final long pid;

        Process(long pid) {
            this.pid = pid;
        }

        @Override
        public Option<Integer> exitCode() {
            return Option.none();
        }

        @Override
        public long pid() {
            return pid;
        }

        @Override
        public Result<Unit> release() {
            fs.log.add("release " + pid);
            if (failingRelease) {
                return Causes.cause("release refused").result();
            }
            released = true;
            forked.add(fs.fork(pid));
            return Result.unitResult();
        }

        @Override
        public Result<Unit> abort() {
            aborted = true;
            fs.exit(pid);
            return failingAbort
                   ? Causes.cause("abort refused").result()
                   : Result.unitResult();
        }
    }
}
