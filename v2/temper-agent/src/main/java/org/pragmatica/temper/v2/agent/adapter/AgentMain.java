package org.pragmatica.temper.v2.agent.adapter;

import java.net.http.HttpClient;
import java.time.Duration;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Contract;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.TerminalOperation;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.book.Retirement;
import org.pragmatica.temper.v2.agent.book.Revocation;
import org.pragmatica.temper.v2.agent.book.UnitStop;
import org.pragmatica.temper.v2.agent.entry.FaultHook;
import org.pragmatica.temper.v2.agent.entry.PollLoop;
import org.pragmatica.temper.v2.agent.guard.Alarm;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.terms.TermsClient;

import static org.pragmatica.lang.Unit.unit;


/// The agent's entry point (design 5.1): read the environment, refuse to start without a key or on a controller that is not
/// local, wire the loop and run it. `assemble` is the whole of it but the run, so the refusals are tested without a process.
/// The poll source and the job book's decisions are the host's (`HostPollSource`, `HostBook`: the guards, `H`, the `b` bound); what
/// is still pending is the answer's extras (window, `H_ctl_override`, acks, self-update: `HostExtras` fails on one it is given),
/// the job book's starting writes and the unit stop (`JobBookWriter`, `PendingUnitStop`: S2 WP8) and the drift guard (PR #202).
/// `revoked[]`, `cancels[]` and `410` are wired: `Revocation` and `Retirement`.
public sealed interface AgentMain {
    @Contract
    static void main(String[] args) {
        runAgent(System.getenv());
    }

    @TerminalOperation
    private static Unit runAgent(Map<String, String> env) {
        return assemble(env).fold(AgentMain::refuse, AgentMain::serve);
    }

    /// The unit stop is WP8's: until its identity-checked stop is wired, `main` runs with one that fails (`PendingUnitStop`).
    static Result<PollLoop> assemble(Map<String, String> env) {
        return assemble(env, PendingUnitStop.pendingUnitStop());
    }

    /// The unit stop is the one seam a test swaps (a recording stop); every other seam is the production one.
    static Result<PollLoop> assemble(Map<String, String> env, UnitStop stop) {
        return AgentEnvironment.read(env).flatMap(config -> AgentEnvironment.stateDir(env).map(dir -> loop(config,
                                                                                                           dir,
                                                                                                           stop)));
    }

    private static PollLoop loop(AgentConfig config, Path dir, UnitStop stop) {
        var hooks = config.fault().map(point -> FaultHook.selected(point, ProcessHalt.halter())).or(FaultHook.none());
        var host = Path.of("/");
        var files = HostAdapters.rootedFiles(host);
        var tickets = BookStores.jsonStore(DiskTickets.diskTickets(HostDirectories.rootedDirectories(host),
                                                                   files,
                                                                   dir.resolve("tickets").toString()));
        var terms = TermsProgram.termsProgram(TermsClient.installed(), dir.toString());
        var disk = HostAdapters.fileStoreDisk();
        var refusals = Refusals.refusals();
        var revocation = Revocation.revocation(tickets,
                                               stop,
                                               FileTicketWrites.fileTicketWrites(dir.resolve("tickets")));
        var writer = JobBookWriter.jobBookWriter(tickets, revocation, Retirement.retirement(tickets, stop));

        return PollLoop.pollLoop(HostPollSource.hostPollSource(files,
                                                               tickets,
                                                               Cgroups.AGENT,
                                                               disk,
                                                               terms,
                                                               refusals,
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
