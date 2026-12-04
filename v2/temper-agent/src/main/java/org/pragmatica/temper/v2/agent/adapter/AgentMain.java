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
import org.pragmatica.temper.v2.agent.entry.FaultHook;
import org.pragmatica.temper.v2.agent.entry.PollLoop;
import org.pragmatica.temper.v2.agent.entry.Unwired;
import org.pragmatica.temper.v2.agent.guard.Alarm;

import static org.pragmatica.lang.Unit.unit;


/// The agent's entry point (design 5.1): read the environment, refuse to start without a key or on a controller that is not
/// local, wire the loop and run it. `assemble` is the whole of it but the run, so the refusals are tested without a process.
/// The seams still `Unwired` (window, job book, drift) are listed in the S2 WP7 facts; they are the places to wire once those
/// merge.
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
        return AgentEnvironment.read(env).flatMap(config -> AgentEnvironment.stateDir(env).map(dir -> loop(config, dir)));
    }

    private static PollLoop loop(AgentConfig config, Path dir) {
        var hooks = config.fault().map(point -> FaultHook.selected(point, ProcessHalt.halter())).or(FaultHook.none());

        return PollLoop.pollLoop(Unwired.source(),
                                 HttpPollTransport.httpPollTransport(HttpClient.newHttpClient(),
                                                                     config.controller(),
                                                                     config.key(),
                                                                     hooks),
                                 Unwired.book(),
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
