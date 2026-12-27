package org.pragmatica.temper.v2.cli;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.adapter.ProtocolSubmitCodec;
import org.pragmatica.temper.v2.cli.wait.Reads;
import org.pragmatica.temper.v2.cli.wait.TicketReading;

import static org.assertj.core.api.Assertions.assertThat;

/// LogTailClientTest (delta-log-laneclose 1.4/1.5): `temper log <id> [--tail N]` prints the controller's log body and applies `--tail` itself:
/// a 10-line body with `--tail 3` prints the last 3 lines, `--tail 0` prints nothing, `--tail -1` (and a tail that is not a number) is a usage error.
class LogTailClientTest {
    private static final String TEN = "l1\nl2\nl3\nl4\nl5\nl6\nl7\nl8\nl9\nl10\n";

    private Cli.Answer run(String... args) {
        return Cli.run(List.of(args), Result.success(env()));
    }

    @Test
    void withoutTail_theWholeBodyIsPrinted() {
        var answer = run("log", "t-1");

        assertThat(answer.code()).isZero();
        assertThat(answer.out()).isEqualTo(TEN);
    }

    @Test
    void tail3_printsTheLastThreeLines() {
        var answer = run("log", "t-1", "--tail", "3");

        assertThat(answer.code()).isZero();
        assertThat(answer.out()).isEqualTo("l8\nl9\nl10\n");
    }

    @Test
    void tailLargerThanTheBody_printsTheWholeBody() {
        assertThat(run("log", "t-1", "--tail", "50").out()).isEqualTo(TEN);
    }

    @Test
    void tail0_printsNothing() {
        var answer = run("log", "t-1", "--tail", "0");

        assertThat(answer.code()).isZero();
        assertThat(answer.out()).isEmpty();
    }

    @Test
    void aNegativeOrNonNumericTail_isAUsageError() {
        assertThat(run("log", "t-1", "--tail", "-1").code()).isEqualTo(30);
        assertThat(run("log", "t-1", "--tail", "many").code()).isEqualTo(30);
        assertThat(run("log", "t-1", "--tail", "-1").out()).isEmpty();
    }

    @Test
    void aBodyWithNoFinalNewline_isPrintedWithoutAnInventedOne() {
        var answer = Cli.run(List.of("log", "t-1", "--tail", "1"), Result.success(env("a\nb")));

        assertThat(answer.out()).isEqualTo("b");
    }

    @Test
    void aFailureOfTheRoute_endsOnItsOwnCode_andPrintsNoBody() {
        var answer = Cli.run(List.of("log", "t-1"), Result.success(env(Refusal.usage("no-record(CANCELLED)").<String> result())));

        assertThat(answer.code()).isEqualTo(30);
        assertThat(answer.out()).isEmpty();
        assertThat(answer.err()).contains("no-record(CANCELLED)");
    }

    private static Env env() {
        return env(TEN);
    }

    private static Env env(String body) {
        return env(Result.success(body));
    }

    private static Env env(Result<String> log) {
        return Env.env(new LogOnly(log),
                       new Reads() {
                           @Override
                           public Result<TicketReading> ticket(String ticketId) {
                               throw new AssertionError("log never polls");
                           }

                           @Override
                           public Result<List<String>> alarms() {
                               throw new AssertionError("log never polls");
                           }
                       },
                       () -> Instant.parse("2026-12-05T10:00:00Z"),
                       _ -> Unit.unit(),
                       Option::none,
                       (_, _) -> Result.success(Unit.unit()),
                       (_, _) -> {
                           throw new AssertionError("log bundles nothing");
                       },
                       ProtocolSubmitCodec.PROTOCOL);
    }

    private record LogOnly(Result<String> log) implements Wire {
        @Override
        public Result<String> reports(String ticketId) {
            throw new AssertionError("no reports are read here");
        }

        @Override
        public Result<String> log(String ticketId) {
            return log;
        }

        @Override
        public Result<String> show(String ticketId) {
            throw new AssertionError("log reads only the log route");
        }

        @Override
        public Result<String> queue(Option<String> host, Option<String> state, Option<String> since) {
            throw new AssertionError("log reads only the log route");
        }

        @Override
        public Result<String> lane(String lane) {
            throw new AssertionError("log reads only the log route");
        }

        @Override
        public Result<String> hosts() {
            throw new AssertionError("log reads only the log route");
        }

        @Override
        public Result<String> alarmsServed() {
            throw new AssertionError("log reads only the log route");
        }

        @Override
        public Result<String> booking(String mode, String cause) {
            return Result.success("{}");
        }

        @Override
        public Result<String> smallSlot(String host, String set, String cause) {
            return Result.success("{}");
        }

        @Override
        public Result<String> memoryLimit(String host, String gib, String cause) {
            return smallSlot(host, gib, cause);
        }

        @Override
        public Result<String> repos() {
            return hosts();
        }

        @Override
        public Result<String> addRepo(String name, String url, String cause) {
            return smallSlot(name, url, cause);
        }

        @Override
        public Result<String> removeRepo(String name, String cause) {
            return smallSlot(name, "", cause);
        }

        @Override
        public Result<String> overbook(String host, String percent, Option<String> jobs, String cause) {
            return Result.success("{}");
        }

        @Override
        public Result<String> cancel(String ticketId, String lane) {
            throw new AssertionError("log reads only the log route");
        }

        @Override
        public Result<String> upload(byte[] bundle) {
            throw new AssertionError("log reads only the log route");
        }

        @Override
        public Result<String> submit(String body) {
            throw new AssertionError("log reads only the log route");
        }
    }
}
