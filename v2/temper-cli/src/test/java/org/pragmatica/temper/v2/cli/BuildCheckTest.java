package org.pragmatica.temper.v2.cli;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.adapter.ProtocolSubmitCodec;
import org.pragmatica.temper.v2.cli.wait.Reads;
import org.pragmatica.temper.v2.cli.wait.TicketReading;

import static org.assertj.core.api.Assertions.assertThat;

/// #403 (T-403-1): a direct jbct plugin goal without `--bootstrap`, and `--tests` reaching integration-test without `--its`, are refused at
/// submit (exit 30, nothing sent) with a message naming the fix; the same arguments with the fix go through.
class BuildCheckTest {
    private static final String HEAD = "0123456789abcdef0123456789abcdef01234567";
    private static final String BLOB = "b".repeat(64);

    private final List<String> calls = new ArrayList<>();

    @Test
    void jbctCheckWithoutBootstrap_isRefusedNamingTheFlag() {
        for (var goal : List.of("jbct:check", "org.pragmatica-lite:jbct-maven-plugin:check", "org.pragmatica-lite:jbct-maven-plugin:1.0.0-rc5:check")) {
            var answer = run(List.of(), List.of("-pl", "integrations/net/http-types", "-am", goal, "-Djbct.skip=false"));

            assertThat(answer.code()).as(goal).isEqualTo(30);
            assertThat(answer.err()).contains("--bootstrap jbct/jbct-maven-plugin");
            assertThat(calls).isEmpty();
        }
    }

    @Test
    void jbctCheckWithBootstrap_goesThrough() {
        var answer = run(List.of("--bootstrap", "jbct/jbct-maven-plugin"),
                         List.of("-pl", "integrations/net/http-types", "-am", "jbct:check", "-Djbct.skip=false"));

        assertThat(answer.code()).as(answer.err()).isZero();
        assertThat(calls).containsExactly("upload", "submit");
    }

    @Test
    void testsReachingIntegrationTestWithoutIts_isRefusedNamingBothWaysOut() {
        for (var phase : List.of("verify", "install", "integration-test")) {
            var answer = run(List.of("--tests", "FooTest"), List.of(phase));

            assertThat(answer.code()).as(phase).isEqualTo(30);
            assertThat(answer.err()).contains("--its").contains("-DskipITs");
            assertThat(calls).isEmpty();
        }
    }

    @Test
    void testsWithItsOrSkipItsOrTestPhase_goThrough() {
        assertThat(run(List.of("--tests", "FooTest", "--its", "FooIT"), List.of("verify")).code()).isZero();
        assertThat(run(List.of("--tests", "FooTest"), List.of("verify", "-DskipITs")).code()).isZero();
        assertThat(run(List.of("--tests", "FooTest"), List.of("test")).code()).isZero();
        assertThat(run(List.of("--full-reason", "CI cannot run it"), List.of("verify")).code()).isZero();
    }

    private Cli.Answer run(List<String> flags, List<String> command) {
        var args = new ArrayList<String>(List.of("build", "--src", "/src", "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4"));

        args.addAll(flags);
        args.add("--");
        args.addAll(command);
        calls.clear();
        return Cli.run(args, Result.success(env()));
    }

    private Env env() {
        var sources = WorkingSources.bundling(Sources.Bundle.bundle(HEAD, new byte[]{1, 2, 3}));

        return Env.env(new Wire() {
                           @Override
                           public Result<String> show(String ticketId) {
                               throw new AssertionError("a submit reads nothing");
                           }

                           @Override
                           public Result<String> queue(Option<String> host, Option<String> state, Option<String> since) {
                               throw new AssertionError("a submit reads nothing");
                           }

                           @Override
                           public Result<String> lane(String lane) {
                               throw new AssertionError("a submit reads nothing");
                           }

                           @Override
                           public Result<String> hosts() {
                               throw new AssertionError("a submit reads nothing");
                           }

                           @Override
                           public Result<String> alarmsServed() {
                               throw new AssertionError("a submit reads nothing");
                           }

                           @Override
                           public Result<String> reports(String ticketId) {
                               throw new AssertionError("no reports are read here");
                           }

                           @Override
                           public Result<String> log(String ticketId) {
                               throw new AssertionError("a submit reads nothing");
                           }

                           @Override
                           public Result<String> cancel(String ticketId, String lane) {
                               throw new AssertionError("a submit cancels nothing");
                           }

                           @Override
                           public Result<String> booking(String mode, String cause) {
                               throw new AssertionError("a submit sets no booking mode");
                           }

                           @Override
                           public Result<String> smallSlot(String host, String set, String cause) {
                               throw new AssertionError("a submit switches no small slot");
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
                               throw new AssertionError("a submit sets no overbook host");
                           }

                           @Override
                           public Result<String> upload(byte[] content) {
                               calls.add("upload");

                               return Result.success(BLOB);
                           }

                           @Override
                           public Result<String> submit(String body) {
                               calls.add("submit");

                               return Result.success("{\"id\":\"t-9\",\"dedup\":false,\"text\":\"ticket t-9\"}");
                           }
                       },
                       new Reads() {
                           @Override
                           public Result<TicketReading> ticket(String ticketId) {
                               throw new AssertionError("a submit never polls");
                           }

                           @Override
                           public Result<List<String>> alarms() {
                               throw new AssertionError("a submit never polls");
                           }
                       },
                       () -> Instant.parse("2026-12-05T10:00:00Z"),
                       _ -> Unit.unit(),
                       Option::none,
                       (_, _) -> Result.success(Unit.unit()),
                       new Sources() {
                           @Override
                           public Result<Bundle> bundle(String directory, String base) {
                               return sources.bundle(directory, base);
                           }

                           @Override
                           public Result<String> definitions(String directory, String spec) {
                               return sources.definitions(directory, spec);
                           }

                       },
                       ProtocolSubmitCodec.PROTOCOL);
    }
}
