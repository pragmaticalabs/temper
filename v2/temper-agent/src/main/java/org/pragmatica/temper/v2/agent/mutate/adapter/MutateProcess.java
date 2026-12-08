package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.pragmatica.json.JsonMapper;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.adapter.HostClock;
import org.pragmatica.temper.v2.agent.mutate.CgroupFs;
import org.pragmatica.temper.v2.agent.mutate.CgroupTree;
import org.pragmatica.temper.v2.agent.mutate.MutantDef;
import org.pragmatica.temper.v2.agent.mutate.MutateDriver;
import org.pragmatica.temper.v2.agent.mutate.MutateMain;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.wait.ExitCodes;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;


/// `temper-agent mutate <job.json>`: the unit's main process (MU1, G2), assembled over the host. It reads the job file, reads
/// definitions file from the prepared workspace only (C-S6-DEFS: the source at the submitted sha pins its bytes; a path that escapes the
/// workspace or a file that is absent is `REFUSED(preflight-undecided)`, exit 12), moves itself into the unit's `driver/` cgroup, and hands
/// the definitions to `MutateMain.run`, whose result is the process's exit code. Any other job it cannot assemble is `USAGE`, said on stderr
/// (the unit's journal). It shares nothing with the agent's poll loop but the jar.
public sealed interface MutateProcess {
    JsonMapper MAPPER = ProtocolJson.mapper();
    Path ROOT = Path.of("/");
    Cause ABSENT_JOB = Causes.cause("The job file is not there");
    Cause ONE_ARGUMENT = Causes.cause("temper-mutate takes one argument: the job file");

    static int start(List<String> args) {
        return start(args, MutateProcess::hostCgroups);
    }

    /// The same start over another kernel edge: `cgroupsOf` makes the cgroup subtree of the unit's directory. Production is `start(args)` (the host's own cgroup v2 directory
    /// and `/proc`); the end-to-end test passes a model, because cgroup delegation and `oom_score_adj` below 0 need privileges a build host does not give a test.
    static int start(List<String> args, Fn1<CgroupFs, Path> cgroupsOf) {
        return Option.from(args.stream().findFirst())
                     .filter(_ -> args.size() == 1)
                     .toResult(ONE_ARGUMENT)
                     .flatMap(path -> assembled(path, cgroupsOf))
                     .onFailure(cause -> System.err.println("temper-mutate refuses to start: " + cause.message()))
                     .fold(MutateProcess::exitOf, MutateProcess::ran);
    }

    private static int exitOf(Cause cause) {
        return cause instanceof WorkspaceMutants.Refused
               ? ExitCodes.exitCode(WaitOutcome.REFUSED)
               : ExitCodes.USAGE;
    }

    private static int ran(Assembly assembly) {
        return MutateMain.run(assembly.definitions(),
                              assembly.job().argv(),
                              assembly.job().pl(),
                              assembly.driver());
    }

    private static CgroupFs hostCgroups(Path unit) {
        return DirCgroupFs.dirCgroupFs(unit, ROOT.resolve("proc"));
    }

    private static Result<Assembly> assembled(String jobPath, Fn1<CgroupFs, Path> cgroupsOf) {
        return HostAdapters.findIn(ROOT, jobPath)
                           .flatMap(found -> found.toResult(ABSENT_JOB))
                           .flatMap(MutateProcess::jobFile)
                           .flatMap(job -> definitions(job).flatMap(definitions -> driver(job, cgroupsOf).map(driver -> Assembly.assembly(definitions,
                                                                                                                                          job,
                                                                                                                                          driver))));
    }

    private static Result<JobFile> jobFile(String text) {
        return MAPPER.readString(text, JobFile.class);
    }

    private static Result<List<MutantDef>> definitions(JobFile job) {
        return WorkspaceMutants.read(Path.of(job.workspace()),
                                     job.mutants());
    }

    private static Result<MutateDriver> driver(JobFile job, Fn1<CgroupFs, Path> cgroupsOf) {
        var unit = Path.of(job.cgroup());
        var workspace = Path.of(job.workspace());
        CgroupFs cgroups = cgroupsOf.apply(unit);

        return CgroupTree.cgroupTree(cgroups,
                                     job.budget(),
                                     job.driverNeed())
                         .flatMap(tree -> tree.joinDriver(ProcessHandle.current().pid())
                                              .map(_ -> tree))
                         .map(tree -> MutateDriver.mutateDriver(WorkspaceEdits.workspaceEdits(workspace),
                                                                CgroupBuild.cgroupBuild(tree,
                                                                                        ProcessLauncher.processLauncher(workspace,
                                                                                                                        Path.of(job.log())),
                                                                                        SurefireReports.surefireReports(workspace),
                                                                                        HostClock.system(),
                                                                                        MutateProcess::sleep),
                                                                DiskRowSink.diskRowSink(Path.of(job.rows()))));
    }

    private static Result<Unit> sleep(Duration duration) {
        return Result.lift(Causes::fromThrowable, () -> Thread.sleep(duration));
    }

    record unused() implements MutateProcess {}

    record Assembly(List<MutantDef> definitions, JobFile job, MutateDriver driver) {
        public Assembly(List<MutantDef> definitions, JobFile job, MutateDriver driver) {
            this.definitions = List.copyOf(definitions);
            this.job = job;
            this.driver = driver;
            Components.nonNull(this);
        }

        public static Assembly assembly(List<MutantDef> definitions, JobFile job, MutateDriver driver) {
            return new Assembly(definitions, job, driver);
        }
    }
}
