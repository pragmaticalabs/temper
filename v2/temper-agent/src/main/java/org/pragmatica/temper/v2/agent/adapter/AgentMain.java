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
import org.pragmatica.temper.v2.agent.book.UnitStop;
import org.pragmatica.temper.v2.agent.entry.FaultHook;
import org.pragmatica.temper.v2.agent.entry.PollLoop;
import org.pragmatica.temper.v2.agent.entry.Unwired;
import org.pragmatica.temper.v2.agent.guard.Alarm;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;

import static org.pragmatica.lang.Unit.unit;


/// The agent's entry point (design 5.1): read the environment, refuse to start without a key or on a controller that is not
/// local, wire the loop and run it. `assemble` is the whole of it but the run, so the refusals are tested without a process.
/// The poll source and the job book's decisions are the host's (`HostPollSource`, `HostBook`: the guards, `H`, the `b` bound); what
/// is still `Unwired` is the answer's extras (window, `H_ctl_override`, acks, self-update), the job book's writes (`UnwiredWriter`,
/// S2 WP8) and the drift guard (PR #202).
public sealed interface AgentMain {
    @Contract
    static void main(String[] args) {
        runAgent(System.getenv());
    }

    @TerminalOperation
    private static Unit runAgent(Map<String, String> env) {
        return assemble(env).fold(AgentMain::refuse, AgentMain::serve);
    }

    static Result<PollLoop> assemble(Map<String, String> env) {
        return assemble(env, HostAdapters.processRunner());
    }

    /// STUB (red): the unit stop is not wired yet.
    static Result<PollLoop> assemble(Map<String, String> env, UnitStop stop) {
        return assemble(env, HostAdapters.processRunner());
    }

    /// The runner is the one process boundary (`systemctl`, the terms program); a test hands a recording one and keeps every other
    /// seam the production one.
    static Result<PollLoop> assemble(Map<String, String> env, CommandRunner runner) {
        return AgentEnvironment.read(env).flatMap(config -> AgentEnvironment.stateDir(env).map(dir -> loop(config,
                                                                                                           dir,
                                                                                                           runner)));
    }

    private static PollLoop loop(AgentConfig config, Path dir, CommandRunner runner) {
        var hooks = config.fault().map(point -> FaultHook.selected(point, ProcessHalt.halter())).or(FaultHook.none());
        var host = Path.of("/");
        var files = HostAdapters.rootedFiles(host);
        var tickets = BookStores.jsonStore(DiskTickets.diskTickets(HostDirectories.rootedDirectories(host),
                                                                   files,
                                                                   dir.resolve("tickets").toString()));
        var terms = TermsProgram.termsProgram(runner, files, dir.toString());
        var disk = HostAdapters.fileStoreDisk();
        var refusals = Refusals.refusals();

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
                                 HostBook.hostBook(files,
                                                   tickets,
                                                   Cgroups.AGENT,
                                                   disk,
                                                   terms,
                                                   new UnwiredWriter(),
                                                   refusals),
                                 Unwired.extras(),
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
