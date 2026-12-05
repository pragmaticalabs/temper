package org.pragmatica.temper.v2.agent.adapter;

import java.time.Duration;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.entry.AgentError;
import org.pragmatica.temper.v2.agent.entry.Backoff;
import org.pragmatica.temper.v2.agent.entry.PollLoop;
import org.pragmatica.temper.v2.agent.guard.Alarm;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.lang.Unit.unit;


/// The agent's period: poll, wait, poll again. A poll failure is logged and retried after the backed-off wait, never fatal
/// (design 5.1 reconnection); the first success returns the wait to the period. The runner ends only when told to stop or when it
/// cannot wait (an interrupted sleep is the process being stopped). A rejected key (`401`) is never retried silently: every
/// attempt raises the local alarm `key-rejected` and the wait stays at the ceiling, because retrying sooner cannot mend it.
/// The sleep, the jitter draw, the log line, the alarm sink and the stop signal are parameters, so a test runs the loop
/// without a clock.
public sealed interface LoopRunner {
    static Unit run(PollLoop loop,
                    Fn1<Result<Unit>, Duration> sleeper,
                    DoubleSupplier jitter,
                    Consumer<String> log,
                    Consumer<Alarm> alarms,
                    BooleanSupplier running) {
        var failures = 0;
        var waiting = true;

        while (waiting && running.getAsBoolean()) {
            var outcome = loop.pollOnce();

            failures = account(outcome, log, alarms, failures);
            waiting = sleeper.apply(wait(outcome, failures, jitter)).isSuccess();
        }

        return unit();
    }

    private static int account(Result<Unit> outcome, Consumer<String> log, Consumer<Alarm> alarms, int before) {
        return outcome.fold(cause -> failed(log, alarms, cause, before), done -> 0);
    }

    private static int failed(Consumer<String> log, Consumer<Alarm> alarms, Cause cause, int before) {
        log.accept("poll failed: " + cause.message());
        keyAlarm(cause).onPresent(alarms);

        return before + 1;
    }

    private static Duration wait(Result<Unit> outcome, int failures, DoubleSupplier jitter) {
        return outcome.fold(cause -> afterFailure(cause, failures, jitter), done -> Backoff.afterSuccess());
    }

    private static Duration afterFailure(Cause cause, int failures, DoubleSupplier jitter) {
        return keyAlarm(cause).isPresent()
               ? Backoff.atCeiling()
               : Backoff.afterFailures(failures, jitter.getAsDouble());
    }

    private static Option<Alarm> keyAlarm(Cause cause) {
        return cause instanceof AgentError.KeyRejected
               ? some(Alarm.KEY_REJECTED)
               : none();
    }

    record unused() implements LoopRunner {}
}
