package org.pragmatica.temper.v2.cli.wait;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.wait.WaitResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;

/// Test fixtures of the wait engine: a fake clock that is also the sleeper (a sleep advances it and returns at once, so no test
/// waits 60 real seconds), a scripted controller keyed by elapsed time, and a parent source the test moves.
final class WaitFixtures {
    static final Instant T0 = Instant.parse("2026-12-04T10:00:00Z");
    static final Duration MINUTE = Duration.ofSeconds(60);

    private WaitFixtures() {}

    static final class FakeTime implements InstantSource, Sleeper {
        private Instant now = T0;

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public Unit sleep(Duration duration) {
            now = now.plus(duration);
            return Unit.unit();
        }

        Duration elapsed() {
            return Duration.between(T0, now);
        }
    }

    /// A parent source the test sets; starts as one live parent.
    static final class FakeParents implements ParentSource {
        Option<Parent> current = some(Parent.parent(4242, T0.minusSeconds(5)));

        /// The parent's view as a function of the elapsed time of the wait.
        Function<Duration, Option<Parent>> by;
        FakeTime time;

        @Override
        public Option<Parent> parent() {
            return by == null
                   ? current
                   : by.apply(time.elapsed());
        }
    }

    /// A scripted controller: each ticket answers as a function of the elapsed time of the wait; every read is logged as `id@seconds`.
    static final class ScriptedReads implements Reads {
        final FakeTime time;
        final Map<String, Function<Duration, Result<TicketReading>>> tickets = new HashMap<>();
        final List<String> log = new ArrayList<>();
        Function<Duration, Result<List<String>>> alarms = at -> Result.success(List.of());

        ScriptedReads(FakeTime time) {
            this.time = time;
        }

        ScriptedReads ticket(String id, Function<Duration, Result<TicketReading>> script) {
            tickets.put(id, script);
            return this;
        }

        @Override
        public Result<TicketReading> ticket(String ticketId) {
            log.add(ticketId + "@" + time.elapsed().toSeconds());
            return tickets.get(ticketId).apply(time.elapsed());
        }

        @Override
        public Result<List<String>> alarms() {
            return alarms.apply(time.elapsed());
        }

        List<String> readsOf(String id) {
            return log.stream().filter(entry -> entry.startsWith(id + "@")).toList();
        }
    }

    static Result<TicketReading> served(Verdict verdict) {
        return Result.success(TicketReading.ticketReading(some(verdict), none(), none()));
    }

    static Result<TicketReading> servedEnded(Verdict verdict, Instant endedAt) {
        return Result.success(TicketReading.ticketReading(some(verdict), some(utc(endedAt)), some("sha256:" + endedAt.getEpochSecond())));
    }

    static Result<TicketReading> noVerdictYet() {
        return Result.success(TicketReading.ticketReading(none(), none(), none()));
    }

    static Result<TicketReading> unreachable() {
        return ReadFailure.Unreachable.unreachable(0, "connection refused").result();
    }

    static UtcInstant utc(Instant instant) {
        return UtcInstant.utcInstant(instant).unwrap();
    }

    static WaitSpec spec(Duration deadline, int unreachLimit, String... ids) {
        return WaitSpec.waitSpec(List.of(ids), deadline, unreachLimit);
    }

    static WaitSpec spec(Duration deadline, String... ids) {
        return spec(deadline, WaitSpec.DEFAULT_UNREACH, ids);
    }

    /// Runs the engine and requires that it produced a result: a failure here is the engine's, not the assertion's under test.
    static WaitResult run(WaitSpec spec, FakeTime time, FakeParents parents, ScriptedReads reads) {
        parents.time = time;
        var result = Waiter.run(spec, time, time, parents, reads);

        assertThat(result.isSuccess()).as("the wait produced a result: %s", result).isTrue();
        return result.unwrap();
    }

    static WaitResult run(WaitSpec spec, FakeTime time, ScriptedReads reads) {
        return run(spec, time, new FakeParents(), reads);
    }
}
