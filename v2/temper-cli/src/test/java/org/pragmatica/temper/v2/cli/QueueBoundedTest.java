package org.pragmatica.temper.v2.cli;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.adapter.ProtocolSubmitCodec;
import org.pragmatica.temper.v2.cli.wait.ReadFailure;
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
        assertThat(rows(answer.out())).isEqualTo(21);
        assertThat(answer.err()).contains("11 older sealed rows cut").contains("--all");
        assertThat(answer.out().trim()).startsWith("[").endsWith("]");
    }

    @Test
    void defaultQueue_keepsTheNewestSealedRows_andAsksTheControllerPerLiveStateAndForADayOfSealed() {
        var answer = run("queue");

        assertThat(answer.out()).contains("\"id\":\"s29\"").doesNotContain("\"id\":\"s9\"");
        assertThat(CALLS).containsExactly("- WAITING -",
                                          "- OFFERED -",
                                          "- RUNNING -",
                                          "- SEALED 2026-12-04T10:00:00Z",
                                          "- INGESTED 2026-12-04T10:00:00Z");
    }

    /// An uploaded record moves a finished ticket to INGESTED: the default listing holds those too, newest first among the sealed.
    @Test
    void defaultQueue_listsTheNewestIngestedRowsBesideTheSealedOnes() {
        var out = run("queue").out();

        assertThat(out).contains("\"id\":\"i1\"").doesNotContain("\"id\":\"s10\"");
        assertThat(out.indexOf("\"id\":\"i1\"")).isLessThan(out.indexOf("\"id\":\"s29\""));
    }

    @Test
    void defaultQueue_printsTheServedObjectsUnchanged() {
        assertThat(run("queue").out()).contains(row("r1", "RUNNING", 59));
    }

    /// #550: a kind added after this verb was written is a row like any other.
    @Test
    void aScriptTicket_isPrintedAsServed_byTheDefaultAndTheFullListing() {
        var script = row("t-s", "QUEUED", 1).replace("}", ",\"spec\":{\"kind\":\"script\",\"args\":[\"ops/check.sh\",\"-pl\"]}}");
        var env = env(new Serving("[" + script + "]", false));

        for (var args : List.of(List.of("queue"), List.of("queue", "--all"))) {
            var answer = Cli.run(args, Result.success(env));

            assertThat(answer.code()).as(args + answer.err()).isZero();
            assertThat(answer.out()).as("" + args).contains(script);
        }
    }

    @Test
    void allFlag_isTheOldFullListing() {
        var answer = run("queue", "--all");

        assertThat(rows(answer.out())).isEqualTo(SEALED_ROWS + 1);
        assertThat(answer.err()).isEmpty();
        assertThat(CALLS).containsExactly("- - -");
    }

    @Test
    void stateAndSince_reachTheRouteAsAsked_andAreNotCapped() {
        var answer = run("queue", "--state", "SEALED", "--since", "2026-12-01T00:00:00Z", "--host", "h1");

        assertThat(rows(answer.out())).isEqualTo(SEALED_ROWS);
        assertThat(answer.err()).isEmpty();
        assertThat(CALLS).containsExactly("h1 SEALED 2026-12-01T00:00:00Z");
    }

    /// #556: an unreadable row's shown state is unknown, so the controller serves it in every state read it may belong to.
    @Test
    void defaultQueue_printsARowServedInSeveralReadsOnce_andGivesItNoSealedPlace() {
        var answer = Cli.run(List.of("queue"), Result.success(env(new Serving(null, false, row("u1", "UNREADABLE", 58)))));

        assertThat(answer.out().split("\"id\":\"u1\"", -1)).hasSize(2);
        assertThat(rows(answer.out())).isEqualTo(22);
        assertThat(answer.err()).contains("11 older sealed rows cut");
    }

    @Test
    void aBodyThatIsNotAnArray_isAProtocolFailure() {
        var answer = Cli.run(List.of("queue"), Result.success(env(new Serving("{\"x\":1}", false))));

        assertThat(answer.code()).isEqualTo(32);
    }

    @Test
    void aControllerFailureOnTheFirstRead_keepsItsOwnExitCodeAndStopsTheReads() {
        CALLS.clear();

        var answer = Cli.run(List.of("queue"), Result.success(env(new Serving(null, true))));

        assertThat(answer.code()).isEqualTo(31);
        assertThat(CALLS).containsExactly("- WAITING -");
    }

    private static final List<String> CALLS = new ArrayList<>();

    private static Cli.Answer run(String... args) {
        CALLS.clear();

        return Cli.run(List.of(args), Result.success(env(new Serving(null, false))));
    }

    private static Env env(Wire wire) {
        return Env.env(wire,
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

    /// The controller's list: one RUNNING ticket among many sealed ones, filtered by the state asked; `fixed` replaces the body.
    /// `everywhere` is a row served in every state read, or null.
    private record Serving(String fixed, boolean refuse, String everywhere) implements Wire {
        Serving(String fixed, boolean refuse) {
            this(fixed, refuse, null);
        }

        @Override
        public Result<String> queue(Option<String> host, Option<String> state, Option<String> since) {
            CALLS.add(host.or("-") + " " + state.or("-") + " " + since.or("-"));

            if (refuse) {
                return ReadFailure.Auth.auth(401, "no").result();
            }

            return Result.success(fixed != null
                                  ? fixed
                                  : "[" + withEverywhere(served(state)) + "]");
        }

        private String withEverywhere(String rows) {
            return everywhere == null
                   ? rows
                   : rows.isEmpty()
                     ? everywhere
                     : rows + "," + everywhere;
        }

        private static String served(Option<String> state) {
            var running = row("r1", "RUNNING", 59);
            var sealed = sealedRows();
            var ingested = row("i1", "INGESTED", 58);

            return state.map(wanted -> switch (wanted) {
                case "RUNNING" -> running;
                case "SEALED" -> sealed;
                case "INGESTED" -> ingested;
                default -> "";
            })
                        .or(running + "," + sealed);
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
        public Result<String> reports(String ticketId) {
            throw new AssertionError("no reports are read here");
        }

        @Override
        public Result<String> log(String ticketId) {
            throw new AssertionError("not read");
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
