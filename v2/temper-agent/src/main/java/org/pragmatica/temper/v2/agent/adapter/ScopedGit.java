package org.pragmatica.temper.v2.agent.adapter;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.Environment;
import org.pragmatica.temper.v2.agent.seam.HostText;


/// The git runner of a host (temper#567): every call of `runner` in a transient scope of its own, with git's share of the agent's memory as its limit, so a git peak kills git and
/// never the agent. The scopes are in `temper-git.slice`, which has no limit of its own (temper#582): the inodes of checked-out files stay charged to it after git has ended, and
/// the kernel cannot free them while a job uses the files. What bounds all git together is only how many run at once. A scope is bound to the agent's unit, so no git outlives an agent that was killed.
///
/// Nothing but git's own answer is a success here. A short `sh` in the scope prints [#ENTERED] and then becomes git: without that line the answer never came from git (`systemd-run`
/// exits 1 without a user bus, which is also how git says "no such object" and "missing prerequisite"). A death by signal is no answer either; the runner's own deadline is not
/// among them, since `runner` reports that as its failure. Each is a failure, which `SourceWorkspace` reads as `NotMade`.
///
/// A fetch has twice the limit (temper#589): git starts its own cleanup of the mirror from it (`gc --auto`), in the same scope. That
/// repack peaked at 414 MiB for the pragmatica mirror and was once killed at 519 MiB; `worktree add` peaked at 286 MiB. MARKED GUESS: twice. It is a limit, not a booking,
/// and `temper.slice` stays as it is (the jobs' memory plus terms.A, the share of the agent and git): what a fetch uses above git's part comes out of what the agent and the jobs
/// leave free in that slice, not out of the host's reserve. The agents used 500 to 611 MiB of anonymous memory of their 1024 MiB when this was written.
///
/// `limit` is in bytes; `uid` is the user whose manager makes the scope.
public record ScopedGit(CommandRunner runner, long limit, String uid) implements CommandRunner {
    /// The line that says git was reached. MARKED GUESS: what `systemd-run` itself writes comes before it, and is dropped.
    private static final String ENTERED = "temper-git-entered";

    /// `XDG_RUNTIME_DIR` is there for `systemd-run` alone (it finds the user manager through it), and it is taken away, with the `INVOCATION_ID` a scope is given, before git starts.
    private static final String ENTER = "printf '%s\\n' " + ENTERED
                                      + "; unset XDG_RUNTIME_DIR INVOCATION_ID; exec \"$@\"";

    private static final long MIB = 1024 * 1024;
    private static final String FETCH = "fetch";
    private static final String CLONE = "clone";
    private static final int FETCH_SHARES = 2;
    /// `128 + signal`: what a caller reads for a child that a signal ended. MARKED GUESS: 137 is read as the memory limit, though a kill by hand or by the host's own shortage looks the same.
    private static final int KILLED = 137;
    private static final int FIRST_SIGNAL = 129;
    private static final int LAST_SIGNAL = 192;
    private static final int NOT_EXECUTABLE = 126;
    private static final int NOT_FOUND = 127;

    public static ScopedGit scopedGit(CommandRunner runner, long limit, String uid) {
        return new ScopedGit(runner, limit, uid);
    }

    @Override
    public Result<CommandOutput> run(List<String> argv) {
        return run(argv,
                   Environment.added(Map.of()));
    }

    @Override
    public Result<CommandOutput> run(List<String> argv, Environment environment) {
        return runner.run(scoped(argv),
                          environment.with("XDG_RUNTIME_DIR", "/run/user/" + uid))
                     .flatMap(output -> answer(step(argv),
                                               output));
    }

    private List<String> scoped(List<String> argv) {
        var scoped = new ArrayList<>(List.of("systemd-run",
                                             "--user",
                                             "--scope",
                                             "--quiet",
                                             "--collect",
                                             "--slice=temper-git.slice",
                                             "-p",
                                             "MemoryMax=" + limitOf(step(argv)),
                                             "-p",
                                             "MemorySwapMax=0",
                                             "-p",
                                             "OOMPolicy=kill",
                                             "-p",
                                             "BindsTo=temper-agent.service",
                                             "-p",
                                             "After=temper-agent.service",
                                             "--",
                                             "/bin/sh",
                                             "-c",
                                             ENTER,
                                             "sh"));

        scoped.addAll(argv);

        return List.copyOf(scoped);
    }

    private long limitOf(String step) {
        return FETCH.equals(step) || CLONE.equals(step)
               ? FETCH_SHARES * limit
               : limit;
    }

    /// The subcommand of a `GitCommand` vector (`git .. -C <dir> <subcommand>`), as a cause names it. Here and not in `GitCommand`: any
    /// `CommandRunner` call may be this runner to a static reach, and the poll step must reach no unit of the workspace maker.
    private static String step(List<String> argv) {
        return argv.stream()
                   .dropWhile(argument -> !argument.equals("-C"))
                   .skip(2)
                   .findFirst()
                   .orElse("command");
    }

    private Result<CommandOutput> answer(String step, CommandOutput output) {
        var printed = output.output();

        return HostText.afterLine(ENTERED, printed).fold(() -> NotEntered.notEntered(step,
                                                                                     output.exit(),
                                                                                     printed)
                                                                         .<CommandOutput> result(),
                                                         said -> ended(step, output.exit(), said));
    }

    private Result<CommandOutput> ended(String step, int exit, String said) {
        if (exit == KILLED) {
            return OutOfMemory.outOfMemory(step, limitOf(step) / MIB).result();
        }

        if (exit >= FIRST_SIGNAL && exit <= LAST_SIGNAL) {
            return Signalled.signalled(step, exit - 128).result();
        }

        return exit == NOT_EXECUTABLE || exit == NOT_FOUND
               ? NotExecuted.notExecuted(step, said).result()
               : Result.success(CommandOutput.commandOutput(exit, said));
    }

    private record NotEntered(String step, int exit, String message) implements Cause {
        static NotEntered notEntered(String step, int exit, String said) {
            return new NotEntered(step,
                                  exit,
                                  "git " + step
                                 + " was not started in its scope: systemd-run exited " + exit
                                 + ": " + said.strip());
        }
    }

    /// What `SourceWorkspace` tells apart: only this end of a fetch is worth a repeat without the cleanup.
    record OutOfMemory(String step, long mib, String message) implements Cause {
        static OutOfMemory outOfMemory(String step, long mib) {
            return new OutOfMemory(step, mib, "git " + step + " ran out of its memory limit of " + mib + " MiB");
        }
    }

    private record Signalled(String step, int signal, String message) implements Cause {
        static Signalled signalled(String step, int signal) {
            return new Signalled(step, signal, "git " + step + " was killed by signal " + signal);
        }
    }

    private record NotExecuted(String step, String said, String message) implements Cause {
        static NotExecuted notExecuted(String step, String said) {
            return new NotExecuted(step, said, "git " + step + " could not be executed: " + said.strip());
        }
    }
}
