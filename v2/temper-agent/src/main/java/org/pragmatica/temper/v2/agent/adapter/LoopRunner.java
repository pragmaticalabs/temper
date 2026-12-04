package org.pragmatica.temper.v2.agent.adapter;

import java.time.Duration;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;

import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.entry.Backoff;
import org.pragmatica.temper.v2.agent.entry.PollLoop;

import static org.pragmatica.lang.Unit.unit;


/// The agent's period: poll, wait, poll again. A poll failure is logged and retried after the backed-off wait, never fatal
/// (design 5.1 reconnection); the first success returns the wait to the period. The runner ends only when told to stop or when it
/// cannot wait (an interrupted sleep is the process being stopped). The sleep, the jitter draw, the log line and the stop
/// signal are parameters, so a test runs the loop without a clock.
public sealed interface LoopRunner {
    static Unit run(PollLoop loop,
                    Fn1<Result<Unit>, Duration> sleeper,
                    DoubleSupplier jitter,
                    Consumer<String> log,
                    BooleanSupplier running) {
        var failures = 0;
        var waiting = true;

        while (waiting && running.getAsBoolean()) {
            failures = poll(loop, log, failures);
            waiting = sleeper.apply(wait(failures, jitter)).isSuccess();
        }

        return unit();
    }

    private static int poll(PollLoop loop, Consumer<String> log, int before) {
        return loop.pollOnce()
                   .fold(cause -> failed(log,
                                         cause.message(),
                                         before),
                         done -> 0);
    }

    private static int failed(Consumer<String> log, String reason, int before) {
        log.accept("poll failed: " + reason);

        return before + 1;
    }

    private static Duration wait(int failures, DoubleSupplier jitter) {
        return failures == 0
               ? Backoff.afterSuccess()
               : Backoff.afterFailures(failures, jitter.getAsDouble());
    }

    record unused() implements LoopRunner {}
}
