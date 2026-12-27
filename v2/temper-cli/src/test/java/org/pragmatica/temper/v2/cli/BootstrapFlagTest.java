package org.pragmatica.temper.v2.cli;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.adapter.ProtocolSubmitCodec;
import org.pragmatica.temper.v2.cli.wait.Reads;
import org.pragmatica.temper.v2.cli.wait.TicketReading;

import static org.assertj.core.api.Assertions.assertThat;

/// `temper build --bootstrap MODULES -- ...` (#379, ruling C-379): MODULES is a comma-separated list of relative module paths, one validated list in the spec. A module carrying a flag, a goal, a property,
/// an absolute path, `..`, whitespace or an empty entry is refused at submit (exit 30, the bad entry named) and sends nothing; a good list goes into the spec as `bootstrap` and no other kind takes the flag.
class BootstrapFlagTest {
    private static final String HEAD = "0123456789abcdef0123456789abcdef01234567";
    private static final String BLOB = "b".repeat(64);

    private final List<String> calls = new ArrayList<>();
    private final List<String> bodies = new ArrayList<>();

    static Stream<Arguments> bad() {
        return Stream.of("-pl", "-DskipTests", "good,-x", "a/-b", "jbct:check", "a=b", "/abs", "../x", "a/../b", "a b", "", "a,", ",a", "a,,b", "a;b")
                     .map(Arguments::of);
    }

    @ParameterizedTest
    @MethodSource("bad")
    void aBadModuleListIsRefusedNamingTheEntryAndSendsNothing(String modules) {
        var answer = run("build", modules);

        assertThat(answer.code()).as(answer.err()).isEqualTo(30);
        assertThat(answer.err()).contains("--bootstrap").contains("module '");
        assertThat(calls).isEmpty();
    }

    @Test
    void aLeadingDashEntryIsNamed() {
        var answer = run("build", "jbct/a,-DskipTests");

        assertThat(answer.code()).isEqualTo(30);
        assertThat(answer.err()).contains("module '-DskipTests'");
        assertThat(calls).isEmpty();
    }

    @Test
    void aGoodListGoesIntoTheSpec() {
        var answer = run("build", "jbct/jbct-maven-plugin,jbct/slice-processor");

        assertThat(answer.code()).as(answer.err()).isZero();
        assertThat(calls).containsExactly("upload", "submit");
        assertThat(bodies.getFirst()).contains("\"bootstrap\":[\"jbct/jbct-maven-plugin\",\"jbct/slice-processor\"]");
    }

    @Test
    void withoutTheFlagTheSpecHasNoBootstrap() {
        var answer = Cli.run(List.of("build", "--src", "/src", "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--full-reason", "CI cannot run it", "--", "verify"), Result.success(env()));

        assertThat(answer.code()).as(answer.err()).isZero();
        assertThat(bodies.getFirst()).as("the spec has no bootstrap key").doesNotContain("bootstrap");
    }

    @Test
    void onlyABuildTakesTheFlag() {
        assertThat(run("exec", "a").code()).isEqualTo(30);
        assertThat(run("mutate", "a").code()).isEqualTo(30);
        assertThat(calls).isEmpty();
    }

    private Cli.Answer run(String kind, String modules) {
        calls.clear();
        bodies.clear();
        return Cli.run(List.of(kind, "--src", "/src", "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--bootstrap", modules, "--", kind.equals("exec") ? "mvn" : "verify"), Result.success(env()));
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
                               bodies.add(body);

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
