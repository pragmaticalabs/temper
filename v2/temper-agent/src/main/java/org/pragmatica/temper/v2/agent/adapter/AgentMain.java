package org.pragmatica.temper.v2.agent.adapter;

import java.net.http.HttpClient;
import java.time.Duration;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Contract;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.TerminalOperation;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.book.Retirement;
import org.pragmatica.temper.v2.agent.book.Revocation;
import org.pragmatica.temper.v2.agent.book.UnitStop;
import org.pragmatica.temper.v2.agent.drift.Rootless;
import org.pragmatica.temper.v2.agent.entry.FaultHook;
import org.pragmatica.temper.v2.agent.entry.PollLoop;
import org.pragmatica.temper.v2.agent.guard.Alarm;
import org.pragmatica.temper.v2.agent.memory.CgroupMount;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.unit.IdentityStop;
import org.pragmatica.temper.v2.agent.unit.JobStart;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;
import org.pragmatica.temper.v2.agent.unit.UnitStarter;

import static org.pragmatica.lang.Unit.unit;


/// The agent's entry point (design 5.1): read the environment, refuse to start without a key or on a controller that is not
/// local, wire the loop and run it. `assemble` is the whole of it but the run, so the refusals are tested without a process.
/// The poll source and the job book's decisions are the host's (`HostPollSource`, `HostBook`: the guards, `H`, the `b` bound, the drift
/// guard read at every poll: `HostDrift`); what is still pending is the answer's extras (window, `H_ctl_override`, acks, self-update:
/// `HostExtras` fails on one it is given). The job book's starting writes (`accept.json`, `grant.json`, the unit start, the discard of older
/// epochs: `JobBookWriter`) and the unit stop (`IdentityStop`) are wired (S-START); `revoked[]`, `cancels[]` and `410` are wired:
/// `Revocation` and `Retirement`.
public sealed interface AgentMain {
    /// The deadline of one `systemctl`, `systemd-run` or window read: a hung command fails the poll, never holds it.
    Duration COMMAND_LIMIT = Duration.ofSeconds(30);
    /// The host's root: the production agent reads the machine it runs on.
    Path HOST = Path.of("/");

    @Contract
    static void main(String[] args) {
        runAgent(System.getenv());
    }

    @TerminalOperation
    private static Unit runAgent(Map<String, String> env) {
        return assemble(env, HOST).fold(AgentMain::refuse, AgentMain::serve);
    }

    /// The production wiring: units start, stop and are read through the host's `systemctl` and `systemd-run` under the user manager
    /// of the job uid (`TEMPER_AGENT_UID`), and the stop checks a unit's recorded identity before it stops anything (`IdentityStop`).
    static Result<PollLoop> assemble(Map<String, String> env, Path host) {
        return CgroupMount.checked(HostAdapters.rootedFiles(host)).flatMap(_ -> assemble(env,
                                                                                         host,
                                                                                         HostAdapters.boundedRunner(COMMAND_LIMIT),
                                                                                         Option.none()));
    }

    /// The unit stop is the one seam a test swaps (a recording stop); every other seam is the production one.
    static Result<PollLoop> assemble(Map<String, String> env, UnitStop stop) {
        return assemble(env, HOST, HostAdapters.boundedRunner(COMMAND_LIMIT), Option.some(stop));
    }

    /// The command seam is the one a test swaps (a runner that answers `systemd-run`, `systemctl` and the window's reads); the
    /// stop is the production one over it.
    static Result<PollLoop> assembleOver(Map<String, String> env, CommandRunner runner) {
        return assemble(env, HOST, runner, Option.none());
    }

    private static Result<PollLoop> assemble(Map<String, String> env,
                                             Path host,
                                             CommandRunner runner,
                                             Option<UnitStop> stop) {
        return Result.all(AgentEnvironment.read(env),
                          AgentEnvironment.stateDir(env),
                          AgentEnvironment.unitArgv(env))
                     .map((config, dir, argv) -> loop(config, dir, argv, host, runner, stop));
    }

    private static PollLoop loop(AgentConfig config,
                                 Path dir,
                                 UnitArgv argv,
                                 Path host,
                                 CommandRunner runner,
                                 Option<UnitStop> swapped) {
        var hooks = config.fault().map(point -> FaultHook.selected(point, ProcessHalt.halter())).or(FaultHook.none());
        var files = HostAdapters.rootedFiles(host);
        var ticketsDir = dir.resolve("tickets");
        var ticketFiles = DiskTickets.diskTickets(HostDirectories.rootedDirectories(host), files, ticketsDir.toString());
        var tickets = BookStores.jsonStore(ticketFiles);
        var terms = TermsProgram.installed(dir.toString(),
                                           List.of(dir.toString(), Rootless.ROOT_DIR));
        var disk = HostAdapters.fileStoreDisk();
        var refusals = Refusals.refusals();
        var identities = UnitIdentityFile.unitIdentityFile(ticketsDir);
        UnitStop stop = swapped.or(() -> IdentityStop.identityStop(runner, argv.manager(), identities));
        var revocation = Revocation.revocation(tickets, stop, FileTicketWrites.fileTicketWrites(ticketsDir));
        var window = RunWindow.runWindow(ticketFiles,
                                         WindowAdapters.reader(host, runner, HostClock.system()));
        var starter = UnitStarter.unitStarter(runner, argv.manager(), argv, identities, stop);
        var writer = JobBookWriter.jobBookWriter(tickets,
                                                 DiskTicketCreation.diskTicketCreation(ticketsDir),
                                                 window,
                                                 JobStart.jobStart(tickets, identities, starter),
                                                 EpochDiscard.epochDiscard(tickets, ticketFiles, revocation),
                                                 revocation,
                                                 Retirement.retirement(tickets, revocation));

        return PollLoop.pollLoop(HostPollSource.hostPollSource(files,
                                                               tickets,
                                                               Cgroups.AGENT,
                                                               disk,
                                                               terms,
                                                               refusals,
                                                               HostDrift.hostDrift(files,
                                                                                   TreeAdapters.rootedTree(host),
                                                                                   runner,
                                                                                   terms),
                                                               alarm -> System.err.println(alarmLine(alarm))),
                                 HttpPollTransport.httpPollTransport(HttpClient.newHttpClient(),
                                                                     config.controller(),
                                                                     config.key(),
                                                                     hooks),
                                 HostBook.hostBook(files, tickets, Cgroups.AGENT, disk, terms, writer, refusals),
                                 HostExtras.hostExtras(revocation),
                                 FileEpochStore.fileEpochStore(dir),
                                 hooks);
    }

    @TerminalOperation
    private static Unit refuse(Cause cause) {
        System.err.println("temper-agent refuses to start: " + cause.message());
        System.exit(2);

        return unit();
    }

    @TerminalOperation
    private static Unit serve(PollLoop loop) {
        return LoopRunner.run(loop,
                              AgentMain::sleep,
                              () -> ThreadLocalRandom.current().nextDouble(),
                              System.err::println,
                              alarm -> System.err.println(alarmLine(alarm)),
                              () -> true);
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
