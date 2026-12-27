package org.pragmatica.temper.v2.agent.adapter;

import java.time.Duration;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Contract;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.TerminalOperation;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.book.Cancellation;
import org.pragmatica.temper.v2.agent.book.Retirement;
import org.pragmatica.temper.v2.agent.book.Revocation;
import org.pragmatica.temper.v2.agent.entry.FaultHook;
import org.pragmatica.temper.v2.agent.entry.PollLoop;
import org.pragmatica.temper.v2.agent.guard.Alarm;
import org.pragmatica.temper.v2.agent.memory.AgentCgroup;
import org.pragmatica.temper.v2.agent.memory.CgroupMount;
import org.pragmatica.temper.v2.agent.mutate.adapter.MutateProcess;
import org.pragmatica.temper.v2.agent.unit.IdentityStop;
import org.pragmatica.temper.v2.agent.book.ProbeStore;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.unit.DockerProbe;
import org.pragmatica.temper.v2.agent.unit.FindingsSource;
import org.pragmatica.temper.v2.agent.unit.JobStart;
import org.pragmatica.temper.v2.agent.unit.TicketProbe;
import org.pragmatica.temper.v2.agent.unit.PinnedImage;
import org.pragmatica.temper.v2.agent.unit.SealSweep;
import org.pragmatica.temper.v2.agent.unit.TicketAlarm;
import org.pragmatica.temper.v2.agent.unit.Sealer;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;
import org.pragmatica.temper.v2.agent.unit.UnitSettle;
import org.pragmatica.temper.v2.agent.unit.UnitStarter;
import org.pragmatica.temper.v2.agent.upload.AckHandler;
import org.pragmatica.temper.v2.agent.upload.RecordUploader;

import static org.pragmatica.lang.Unit.unit;


/// The agent's entry point (design 5.1): read the environment, refuse to start without a key or on an unprotected link
/// to the controller, wire the loop and run it. `assemble` is the whole of it but the run, so the refusals are tested without a process.
/// The poll source and the job book's decisions are the host's (`HostPollSource`, `HostBook`: the guards, `H`, the `b` bound, the drift
/// guard read at every poll: `HostDrift`); what is still pending is the answer's extras (self-update:
/// `HostExtras` fails on one it is given). The seal chain is wired (S-START-b): a sweep per poll reads each started unit through the job uid's
/// manager and seals an ended one (`SealSweep`, `Sealer`, `DiskRecordWriter`, `RecordEncoding`), `sealed[]` lists the durable records with their
/// hashes, `held[]` and `unknown[]` are the book's. The job book's starting writes (`accept.json`, `grant.json`, the unit start, the discard of older
/// epochs: `JobBookWriter`) and the unit stop (`IdentityStop`) are wired (S-START); `revoked[]`, `cancels[]` and `410` are wired:
/// `Revocation` and `Retirement`.
public sealed interface AgentMain {
    /// The deadline of one `systemctl`, `systemd-run` or window read: a hung command fails the poll, never holds it.
    int PROBE_WORKERS = 4;
    Duration COMMAND_LIMIT = Duration.ofSeconds(30);
    /// The host's root: the production agent reads the machine it runs on.
    Path HOST = Path.of("/");
    /// The argument that makes the agent's jar the mutate driver instead of the agent.
    String MUTATE = "mutate";
    /// The argument that makes the agent print the TIP its jar was built for and exit (C-RELEASE-R1: the release smoke checks it).
    String VERSION = "--version";

    @Contract
    static void main(String[] args) {
        versionAsked(args).fold(() -> mutating(args).fold(() -> runAgent(System.getenv()),
                                                          rest -> exit(MutateProcess.start(rest))),
                                _ -> printVersion());
    }

    private static Option<Unit> versionAsked(String[] args) {
        return Option.option(args)
                     .filter(given -> given.length == 1 && given[0].equals(VERSION))
                     .map(_ -> unit());
    }

    /// The TIP the build stamped into the jar's manifest (`Implementation-Version` = `-Dtemper.tip`, "dev" by default); "dev" outside a jar.
    static String version() {
        return Option.option(AgentMain.class.getPackage())
                     .flatMap(found -> Option.option(found.getImplementationVersion()))
                     .or("dev");
    }

    @TerminalOperation
    private static Unit printVersion() {
        System.out.println(version());

        return unit();
    }

    /// `temper-agent mutate <job.json>` is the mutate unit's main process (MU1, G2: `job.sh` execs it); the arguments after `mutate`.
    private static Option<List<String>> mutating(String[] args) {
        return Option.option(args)
                     .filter(given -> given.length > 0 && given[0].equals(MUTATE))
                     .map(given -> List.of(given).subList(1, given.length));
    }

    @TerminalOperation
    private static Unit exit(int code) {
        System.exit(code);

        return unit();
    }

    @TerminalOperation
    private static Unit runAgent(Map<String, String> env) {
        return run(env, HOST, AgentMain::sleep, () -> true, built -> built).fold(AgentMain::refuse, done -> done);
    }

    /// The entry path: assemble, hand the built loop through `adjust`, then run it while `running` holds, waiting with `sleeper` between
    /// polls. A refusal is the failure and no poll was made; `main` turns it into exit 2 (`refuse`). The sleeper, the stop signal and
    /// `adjust` are parameters so a test drives the real start of the loop without a clock and swaps the loop's snapshot source and
    /// transport for counting fakes; production passes the identity.
    @TerminalOperation
    static Result<Unit> run(Map<String, String> env,
                            Path host,
                            Fn1<Result<Unit>, Duration> sleeper,
                            BooleanSupplier running,
                            Fn1<PollLoop, PollLoop> adjust) {
        return run(env, host, AgentSeams.production(), sleeper, running, adjust);
    }

    /// The same entry over the given seams (`AgentSeams`): the host's command seam, the stop's decoration and the sweep's alarm sink.
    @TerminalOperation
    static Result<Unit> run(Map<String, String> env,
                            Path host,
                            AgentSeams seams,
                            Fn1<Result<Unit>, Duration> sleeper,
                            BooleanSupplier running,
                            Fn1<PollLoop, PollLoop> adjust) {
        return assemble(env, host, seams).map(adjust::apply)
                       .map(loop -> serve(loop, sleeper, running));
    }

    /// The production wiring over the host rooted at `host` (production: `/`): the cgroup2 mount is checked first (N1: a mount carrying
    /// `memory_localevents` refuses the start, so no loop exists to poll), then units start, stop and are read through the host's
    /// `systemctl` and `systemd-run` under the user manager of the job uid (`TEMPER_AGENT_UID`), and the stop checks a unit's recorded
    /// identity before it stops anything (`IdentityStop`). The command seam, the stop's decoration and the alarm sink are the given `AgentSeams`
    /// (production: `AgentSeams.production()`).
    static Result<PollLoop> assemble(Map<String, String> env, Path host, AgentSeams seams) {
        return CgroupMount.checked(HostAdapters.rootedFiles(host)).flatMap(_ -> assembled(env, host, seams));
    }

    private static Result<PollLoop> assembled(Map<String, String> env, Path host, AgentSeams seams) {
        return Result.all(AgentEnvironment.read(env),
                          AgentEnvironment.stateDir(env),
                          AgentEnvironment.unitArgv(env),
                          AgentEnvironment.gitMax(env),
                          AgentCgroup.read(HostAdapters.rootedFiles(host)))
                     .map((config, dir, argv, gitMax, agent) -> loop(config, dir, argv, gitMax, agent, host, seams));
    }

    private static PollLoop loop(AgentConfig config,
                                 Path dir,
                                 UnitArgv plain,
                                 long gitMax,
                                 AgentCgroup agent,
                                 Path host,
                                 AgentSeams seams) {
        var runner = seams.runner();
        var argv = plain.withLayout(UnitArgv.Layout.layout(dir.resolve("ws").toString(),
                                                           dir.resolve("mirror").toString(),
                                                           dir.resolve("out").toString(),
                                                           dir.resolve("jobs").toString())
                                                   .capturingWindowIn(agent.parent()));
        var hooks = config.fault().map(point -> FaultHook.selected(point, ProcessHalt.halter())).or(FaultHook.none());
        var files = HostAdapters.rootedFiles(host);
        var ticketsDir = dir.resolve("tickets");
        var onDisk = onHost(host, ticketsDir);
        var ticketFiles = DiskTickets.diskTickets(HostDirectories.rootedDirectories(host), files, ticketsDir.toString());
        var tickets = BookStores.jsonStore(ticketFiles);
        var terms = TermsProgram.installed(dir.toString(),
                                           WriteRoots.roots(dir.toString()));
        var disk = HostAdapters.fileStoreDisk();
        var refusals = Refusals.refusals(System.err::println);
        var identities = UnitIdentityFile.unitIdentityFile(onDisk);
        var stop = seams.stopping().apply(IdentityStop.identityStop(runner, argv.manager(), identities));
        var pinned = PinnedSampler.pinnedSampler(files,
                                                 onHost(host, dir.resolve("out")),
                                                 agent,
                                                 PinnedSampler.running(HostDirectories.rootedDirectories(host), agent));
        var window = RunWindow.runWindow(ticketFiles,
                                         WindowAdapters.reader(host,
                                                               runner,
                                                               HostClock.system()),
                                         agent,
                                         dir.resolve("out").toString())
                              .withSampler(pinned);
        var probes = ProbeFile.probeFile(onDisk);
        var starter = UnitStarter.unitStarter(runner, argv.manager(), argv, identities, stop, agent, tickets::grantedAt);
        var unknowns = Unknowns.unknowns();
        var overbooking = Overbooking.overbooking(HostClock.system());
        var failures = Failures.failures();
        var restarts = Restarts.restarts(dir, HostClock.system());
        Consumer<TicketAlarm> alarms = ((Consumer<TicketAlarm>) failures::record).andThen(seams.alarms());
        var imageGate = seams.dockerChecked()
                        ? ImageGate.pending()
                        : ImageGate.unguarded();
        var images = seams.dockerChecked()
                     ? keptImages(runner,
                                  argv.manager().uid(),
                                  alarms,
                                  failures,
                                  imageGate)
                     : Unit.unit();
        var sampled = sampling(pinned);
        var sealer = Sealer.sealer(runner,
                                   argv.manager(),
                                   window,
                                   tickets,
                                   RecordEncoding.jsonCodec(),
                                   DiskRecordWriter.diskRecordWriter(onDisk),
                                   stop,
                                   UnitSettle.unitSettle(stop, seams.clock()),
                                   GuardedFindingsSource.guarded(sealedFindings(seams.dockerProbed(),
                                                                                seams.findings()
                                                                                     .or(() -> ReportFindings.reportFindings(onHost(host,
                                                                                                                                    dir.resolve("ws")),
                                                                                                                             onHost(host,
                                                                                                                                    dir.resolve("out")),
                                                                                                                             System.err::println)),
                                                                                probes),
                                                                 onDisk),
                                   GuardedArchiveStore.guarded(DiskArchiveStore.diskArchiveStore(onDisk,
                                                                                                 onHost(host,
                                                                                                        dir.resolve("ws")),
                                                                                                 onHost(host,
                                                                                                        dir.resolve("out"))),
                                                               onDisk),
                                   identities,
                                   ExitFactsFile.exitFactsFile(onDisk));
        var client = config.link().client(HttpRecordTransport.TIMEOUT);
        var care = seams.mirrorCare(runner,
                                    argv.manager().uid(),
                                    failures);
        var uploads = worker("temper-agent-uploads");
        var prepares = worker("temper-agent-prepares");
        var sources = seams.preparations()
                           .or(() -> JobSources.jobSources(HttpSourceFetch.httpSourceFetch(client,
                                                                                           config.controller(),
                                                                                           config.key()),
                                                           seams.gitRunner(gitMax,
                                                                           argv.manager().uid()),
                                                           care,
                                                           onHost(host,
                                                                  dir.resolve("mirror")),
                                                           onHost(host,
                                                                  dir.resolve("ws")),
                                                           onHost(host,
                                                                  dir.resolve("jobs")),
                                                           seams.prepareDeadline(),
                                                           HostClock.system(),
                                                           prepares));
        var revocation = Revocation.revocation(tickets, stop, FileTicketWrites.fileTicketWrites(onDisk), sources::forget);
        var sweep = SealSweep.sealSweep(tickets,
                                        identities,
                                        runner,
                                        argv.manager(),
                                        sealer,
                                        config.host(),
                                        HostPollSource.AGENT_VERSION,
                                        HostClock.system(),
                                        sources,
                                        alarms);
        var creation = ticketFiles.noting(DiskTicketCreation.diskTicketCreation(onDisk));
        var bytes = DiskTicketBytes.diskTicketBytes(ticketFiles, files, host, ticketsDir.toString());
        var buffer = DiskUploadBuffer.diskUploadBuffer(onDisk, ticketFiles);
        Consumer<Alarm> raised = alarm -> System.err.println(alarmLine(alarm));
        var writer = JobBookWriter.jobBookWriter(tickets,
                                                 creation,
                                                 window,
                                                 JobStart.jobStart(tickets,
                                                                   identities,
                                                                   starter,
                                                                   sources,
                                                                   ticketProbe(seams.dockerProbed(),
                                                                               probes,
                                                                               DockerProbe.dockerProbe(runner,
                                                                                                       argv.manager()
                                                                                                           .uid(),
                                                                                                       PinnedImage.REQUIRED,
                                                                                                       PinnedImage.POSTGRES,
                                                                                                       probes,
                                                                                                       alarms)),
                                                                   DiskRecordWriter.diskRecordWriter(onDisk)::confirm),
                                                 EpochDiscard.epochDiscard(tickets, ticketFiles, revocation),
                                                 revocation,
                                                 Retirement.retirement(tickets, revocation),
                                                 sweep);
        // temper#568: before the first poll the agent alone owns the mirrors and nothing has stopped or cancelled a ticket yet.
        var recovered = StartRecovery.startRecovery(tickets,
                                                    starter,
                                                    care,
                                                    HostDirectories.rootedDirectories(host),
                                                    dir.resolve("mirror"),
                                                    onHost(host,
                                                           dir.resolve("mirror")),
                                                    failures,
                                                    alarms)
                                     .recover();

        return PollLoop.pollLoop(HostPollSource.hostPollSource(files,
                                                               tickets,
                                                               bytes,
                                                               agent,
                                                               disk,
                                                               terms,
                                                               refusals,
                                                               unknowns,
                                                               overbooking,
                                                               failures,
                                                               restarts,
                                                               LoggedDrift.loggedDrift(HostDrift.hostDrift(files,
                                                                                                           TreeAdapters.rootedTree(host),
                                                                                                           runner,
                                                                                                           terms),
                                                                                       System.err::println),
                                                               raised,
                                                               imageGate,
                                                               HostMirrors.hostMirrors(HostDirectories.rootedDirectories(host),
                                                                                       dir.resolve("mirror").toString(),
                                                                                       care)),
                                 HttpPollTransport.httpPollTransport(client, config.controller(), config.key(), hooks),
                                 HostBook.hostBook(files,
                                                   tickets,
                                                   agent,
                                                   disk,
                                                   terms,
                                                   writer,
                                                   refusals,
                                                   unknowns,
                                                   overbooking,
                                                   alarms,
                                                   imageGate),
                                 HostExtras.hostExtras(Cancellation.cancellation(tickets,
                                                                                 creation,
                                                                                 revocation,
                                                                                 identities),
                                                       AckHandler.ackHandler(buffer, System.err::println),
                                                       UploadWorker.uploadWorker(RecordUploader.recordUploader(bytes,
                                                                                                               buffer,
                                                                                                               HttpRecordTransport.httpRecordTransport(client,
                                                                                                                                                       config.controller(),
                                                                                                                                                       config.key()),
                                                                                                               raised),
                                                                                 uploads,
                                                                                 alarms,
                                                                                 Quarantine.quarantine(onHost(host,
                                                                                                              ticketsDir),
                                                                                                       onHost(host,
                                                                                                              dir.resolve("quarantine")))),
                                                       bytes,
                                                       GcWorker.gcWorker(onHost(host, dir),
                                                                         ticketFiles,
                                                                         worker("temper-agent-gc"),
                                                                         HostClock.system(),
                                                                         alarms),
                                                       MirrorFetch.mirrorFetch(onHost(host, dir),
                                                                               seams.cloneRunner(gitMax,
                                                                                                 argv.manager().uid()),
                                                                               worker("temper-agent-mirrors"),
                                                                               HostClock.system(),
                                                                               alarms,
                                                                               failures::clear),
                                                       alarms),
                                 FileEpochStore.fileEpochStore(dir),
                                 hooks);
    }

    /// Auto-sizing S1: the pinned-memory sampler runs on its own thread and its own fixed-rate schedule, never in the poll loop (whose wait is 5-60 s). Its running set is the job units that exist in the agent's cgroup parent
    /// (`PinnedSampler.running`), so it covers a job adopted after an agent restart from its first tick and never scans the tickets directory (`TicketListingGrowsWithTheTicketsDirectoryTest`).
    private static Unit sampling(PinnedSampler sampler) {
        return sampler.start(Executors.newSingleThreadScheduledExecutor(task -> Thread.ofPlatform()
                                                                                      .daemon()
                                                                                      .name("temper-agent-pinned-sampler")
                                                                                      .unstarted(task)));
    }

    /// #414: the pinned images are kept in the background, one thread, never on a ticket's path; the host-level alarm is `failures`' entry and clears when the images are there.
    private static Unit keptImages(CommandRunner runner,
                                   String uid,
                                   Consumer<TicketAlarm> alarms,
                                   Failures failures,
                                   ImageGate gate) {
        return ImagePuller.imagePuller(runner, uid, PinnedImage.REQUIRED, alarms, failures::clear, gate).start(Executors.newSingleThreadScheduledExecutor(task -> Thread.ofPlatform()
                                                                                                                                                                        .daemon()
                                                                                                                                                                        .name("temper-agent-images")
                                                                                                                                                                        .unstarted(task)));
    }

    /// #414, #489: the findings the sealer reads. Only a probed seam (`AgentSeams.dockerProbed`) gates `PASSED` on the docker probe's outcome (`ProbedFindings`); every other (a test's seams; production is probed since C-T513), reads the findings bare, so neither a recorded outcome nor a missing one (a ticket the agent adopted without having started it) reaches the cause.
    public static FindingsSource sealedFindings(boolean probed, FindingsSource findings, ProbeStore probes) {
        return probed
               ? ProbedFindings.probedFindings(findings, probes)
               : findings;
    }

    /// #414: the probe of a ticket's start. A seam about docker (`AgentSeams.dockerProbed`) runs the docker probe on its own thread (never on the poll); every other (a test's seams; production is probed since C-T513), records `passed` at once; `sealedFindings` gives the same split to the findings the sealer reads.
    public static TicketProbe ticketProbe(boolean probed, ProbeStore probes, DockerProbe probe) {
        return probed
               ? BackgroundProbe.backgroundProbe(probe, probes, probeWorkers())
               : TicketProbe.recording(probes);
    }

    /// A few threads for the probes (a hung probe holds one until the runner's deadline kills its command, so the other tickets' probes go on): daemon, created on first use.
    private static ExecutorService probeWorkers() {
        return Executors.newFixedThreadPool(PROBE_WORKERS,
                                            task -> Thread.ofPlatform()
                                                          .daemon()
                                                          .name("temper-agent-docker-probe")
                                                          .unstarted(task));
    }

    /// A background worker: ONE thread (daemon), so what it runs is serialised and a hung task shows as one stuck worker. There is one per kind of work (uploads, prepares: C-V241-R1 ruling), so a hung upload never delays a prepare.
    private static ExecutorService worker(String name) {
        return Executors.newSingleThreadExecutor(task -> Thread.ofPlatform()
                                                               .daemon()
                                                               .name(name)
                                                               .unstarted(task));
    }

    /// The place on the disk of a path the host's files name: the reads address the host's own namespace (`HostFiles`, rooted at `host`), so
    /// the writes of the same directory go under the same root (production: `/`, the path itself).
    private static Path onHost(Path host, Path path) {
        return path.isAbsolute()
               ? host.resolve("." + path)
                     .normalize()
               : path;
    }

    @TerminalOperation
    private static Unit refuse(Cause cause) {
        System.err.println("temper-agent refuses to start: " + cause.message());
        System.exit(2);

        return unit();
    }

    @TerminalOperation
    private static Unit serve(PollLoop loop, Fn1<Result<Unit>, Duration> sleeper, BooleanSupplier running) {
        return LoopRunner.run(loop,
                              sleeper,
                              () -> ThreadLocalRandom.current().nextDouble(),
                              System.err::println,
                              alarm -> System.err.println(alarmLine(alarm)),
                              running);
    }

    /// The journal line of a raised local alarm: the unit's stderr is the journal, so this is how an operator finds it.
    static String alarmLine(Alarm alarm) {
        return "temper-agent alarm raised: " + alarm.text();
    }

    private static Result<Unit> sleep(Duration duration) {
        return Result.lift(Causes::fromThrowable, () -> Thread.sleep(duration));
    }

    record unused() implements AgentMain {}
}
