package org.pragmatica.temper.v2.cli;

import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.adapter.ProtocolSubmitCodec;
import org.pragmatica.temper.v2.cli.wait.Reads;
import org.pragmatica.temper.v2.cli.wait.TicketReading;

import static org.assertj.core.api.Assertions.assertThat;

/// #504: the default `temper queue` answers "is the queue stalled": every live ticket and a bounded tail of sealed ones, never
/// the whole history; the cut is told on stderr so stdout stays one JSON array.
class QueueBoundedTest {
    private static final int SEALED_ROWS = 30;

    private static String row(String id, String state, int minute) {
        return "{\"id\":\"" + id + "\",\"state\":\"" + state + "\",\"submitted_at\":\"2026-12-05T09:" + "%02d".formatted(minute)
               + ":00Z\"}";
    }

    private static String sealedRows() {
        return IntStream.range(0, SEALED_ROWS)
                        .mapToObj(i -> row("s" + i, "SEALED", i))
                        .collect(Collectors.joining(","));
    }

    private static int rows(String out) {
        return out.split("\"state\"", -1).length - 1;
    }

    @Test
    void defaultQueue_showsTheRunningTicketAndOnlyABoundedTailOfSealed() {
        var answer = run("queue");

        assertThat(answer.out()).contains("\"id\":\"r1\"");
        assertThat(rows(answer.out())).isLessThanOrEqualTo(21);
        assertThat(answer.err()).contains("--all");
        assertThat(answer.out().trim()).startsWith("[").endsWith("]");
    }

    @Test
    void allFlag_isTheOldFullListing() {
        assertThat(rows(run("queue", "--all").out())).isEqualTo(SEALED_ROWS + 1);
    }

    private static Cli.Answer run(String... args) {
        return Cli.run(List.of(args), Result.success(env()));
    }

    private static Env env() {
        return Env.env(new Serving(),
                       new Reads() {
                           @Override
                           public Result<TicketReading> ticket(String ticketId) {
                               throw new AssertionError("a plain verb never polls");
                           }

                           @Override
                           public Result<List<String>> alarms() {
                               throw new AssertionError("a plain verb never polls");
                           }
                       },
                       () -> Instant.parse("2026-12-05T10:00:00Z"),
                       _ -> Unit.unit(),
                       Option::none,
                       (_, _) -> Result.success(Unit.unit()),
                       (_, _) -> {
                           throw new AssertionError("a plain verb bundles nothing");
                       },
                       ProtocolSubmitCodec.PROTOCOL);
    }

    /// The controller's list: one RUNNING ticket among many sealed ones.
    private record Serving() implements Wire {
        @Override
        public Result<String> queue(Option<String> host) {
            return Result.success("[" + row("r1", "RUNNING", 59) + "," + sealedRows() + "]");
        }

        @Override
        public Result<String> show(String ticketId) {
            throw new AssertionError("not read");
        }

        @Override
        public Result<String> lane(String lane) {
            throw new AssertionError("not read");
        }

        @Override
        public Result<String> hosts() {
            throw new AssertionError("not read");
        }

        @Override
        public Result<String> alarmsServed() {
            throw new AssertionError("not read");
        }

        @Override
        public Result<String> log(String ticketId) {
            throw new AssertionError("not read");
        }

        @Override
        public Result<String> cancel(String ticketId, String lane) {
            throw new AssertionError("not read");
        }

        @Override
        public Result<String> upload(byte[] bundle) {
            throw new AssertionError("not read");
        }

        @Override
        public Result<String> submit(String body) {
            throw new AssertionError("not read");
        }
    }
}
