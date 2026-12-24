package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.nio.file.Files;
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
import org.pragmatica.temper.v2.agent.mutate.MutantBuild;
import org.pragmatica.temper.v2.protocol.spec.MutantDef;
import org.pragmatica.temper.v2.agent.mutate.MutateDriver;
import org.pragmatica.temper.v2.agent.mutate.MutateMain;
import org.pragmatica.temper.v2.agent.seam.HostText;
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
    /// The file the reason of a refusal is written to, and the longest line of it the seal carries.
    String REFUSED_FILE = "refused";
    int REASON_LIMIT = 400;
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

    /// The driver's run, then the unit's own memory figures as its last act (#577), beside the build log where the unit's copies go.
    private static int ran(Assembly assembly) {
        return OwnMemoryCopy.kept(assembly.cgroups(),
                                  Path.of(assembly.job().log()).getParent(),
                                  MutateMain.run(assembly.definitions(),
                                                 assembly.job().argv(),
                                                 assembly.job().pl(),
                                                 assembly.driver()));
    }

    private static CgroupFs hostCgroups(Path unit) {
        return DirCgroupFs.dirCgroupFs(unit, ROOT.resolve("proc"));
    }

    private static Result<Assembly> assembled(String jobPath, Fn1<CgroupFs, Path> cgroupsOf) {
        return HostAdapters.findIn(ROOT, jobPath)
                           .flatMap(found -> found.toResult(ABSENT_JOB))
                           .flatMap(MutateProcess::jobFile)
                           .flatMap(job -> definitions(job).flatMap(definitions -> assembly(definitions,
                                                                                            job,
                                                                                            cgroupsOf.apply(Path.of(job.cgroup())))));
    }

    private static Result<Assembly> assembly(List<MutantDef> definitions, JobFile job, CgroupFs cgroups) {
        return driver(job, cgroups).map(driver -> Assembly.assembly(definitions, job, cgroups, driver));
    }

    private static Result<JobFile> jobFile(String text) {
        return MAPPER.readString(text, JobFile.class);
    }

    private static Result<List<MutantDef>> definitions(JobFile job) {
        return WorkspaceMutants.read(Path.of(job.workspace()),
                                     job.mutants())
                               .fold(cause -> told(job, cause),
                                     Result::success);
    }

    /// Hands the refusal's reason to the seal: `<out>/refused` (the file beside the build log, which `job.sh` puts in the unit's out directory) holds the one line `WorkspaceMutants.Refused` carries, and
    /// `ReportFindings.cause` reads it for rc 12, so the sealed record names why, where stderr is the unit's journal only root can read (#406). The refusal is the answer either way: a reason that could not be written
    /// leaves the record without its cause (design-out of a second failure, no retry) and the unit still ends 12.
    private static Result<List<MutantDef>> told(JobFile job, Cause cause) {
        return cause instanceof WorkspaceMutants.Refused refused
               ? written(Path.of(job.log()).resolveSibling(REFUSED_FILE),
                         reasonLine(refused)).fold(_ -> cause.<List<MutantDef>> result(),
                                                   _ -> cause.<List<MutantDef>> result())
               : cause.result();
    }

    /// The reason as one line of single spaces (`HostText.squeezed`), cut at `REASON_LIMIT` characters.
    private static String reasonLine(WorkspaceMutants.Refused refused) {
        return HostText.squeezed(refused.reason())
                       .chars()
                       .limit(REASON_LIMIT)
                       .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
                       .toString();
    }

    private static Result<Unit> written(Path file, String text) {
        return Result.lift(Causes::fromThrowable,
                           () -> Files.createDirectories(file.getParent()))
                     .flatMap(_ -> Result.lift(Causes::fromThrowable,
                                               () -> Files.writeString(file, text + "\n")))
                     .map(_ -> Unit.unit());
    }

    private static Result<MutateDriver> driver(JobFile job, CgroupFs cgroups) {
        var workspace = Path.of(job.workspace());

        return CgroupTree.cgroupTree(cgroups,
                                     job.budget(),
                                     job.driverNeed())
                         .flatMap(tree -> tree.joinDriver(ProcessHandle.current().pid())
                                              .map(_ -> tree))
                         .map(tree -> MutateDriver.mutateDriver(WorkspaceEdits.workspaceEdits(workspace),
                                                                builds(job, tree, workspace),
                                                                DiskRowSink.diskRowSink(Path.of(job.rows())),
                                                                LogNotes.logNotes(Path.of(job.log()))));
    }

    private static MutantBuild builds(JobFile job, CgroupTree tree, Path workspace) {
        var log = Path.of(job.log());
        var builds = CgroupBuild.cgroupBuild(tree,
                                             ProcessLauncher.processLauncher(workspace, log),
                                             SurefireReports.surefireReports(workspace),
                                             HostClock.system(),
                                             MutateProcess::sleep);

        return job.underBooked()
               ? HeapBoundBuild.heapBoundBuild(builds, log)
               : builds;
    }

    private static Result<Unit> sleep(Duration duration) {
        return Result.lift(Causes::fromThrowable, () -> Thread.sleep(duration));
    }

    record unused() implements MutateProcess {}

    record Assembly(List<MutantDef> definitions, JobFile job, CgroupFs cgroups, MutateDriver driver) {
        public Assembly(List<MutantDef> definitions, JobFile job, CgroupFs cgroups, MutateDriver driver) {
            this.definitions = List.copyOf(definitions);
            this.job = job;
            this.cgroups = cgroups;
            this.driver = driver;
            Components.nonNull(this);
        }

        public static Assembly assembly(List<MutantDef> definitions,
                                        JobFile job,
                                        CgroupFs cgroups,
                                        MutateDriver driver) {
            return new Assembly(definitions, job, cgroups, driver);
        }
    }
}
