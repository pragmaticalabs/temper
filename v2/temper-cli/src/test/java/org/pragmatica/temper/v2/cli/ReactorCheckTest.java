package org.pragmatica.temper.v2.cli;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.adapter.ProtocolSubmitCodec;
import org.pragmatica.temper.v2.cli.wait.Reads;
import org.pragmatica.temper.v2.cli.wait.TicketReading;

import static org.assertj.core.api.Assertions.assertThat;

/// A project selection without `-am` is refused at submit (#372, C-372b): an argv check, no pom read. Every selector spelling without
/// `-am`/`--also-make` is exit 30 that sends nothing; with either present, or with no selector at all, the submit goes through.
class ReactorCheckTest {
    private static final String HEAD = "0123456789abcdef0123456789abcdef01234567";
    private static final String BLOB = "b".repeat(64);

    private final List<String> calls = new ArrayList<>();

    static Stream<Arguments> selections() {
        return Stream.of(List.of("-pl", "x"),
                         List.of("-plx"),
                         List.of("-pl=x"),
                         List.of("--projects", "x"),
                         List.of("--projects=x"),
                         List.of("-rf", "x"),
                         List.of("-rfx"),
                         List.of("-rf=x"),
                         List.of("--resume-from", "x"),
                         List.of("--resume-from=x"),
                         List.of("-pl", "!x"),
                         List.of("-pl", "a", "-pl", "b"),
                         List.of("-f", "v2/pom.xml", "-pl", "x"),
                         List.of("-pl", "x", "-amd", "-Dteam=1"))
                     .map(Arguments::of);
    }

    @ParameterizedTest
    @MethodSource("selections")
    void everySelectorSpellingWithoutAlsoMake_isRefusedNamingTheFix(List<String> selection) {
        var answer = build(selection);

        assertThat(answer.code()).isEqualTo(30);
        assertThat(answer.err()).contains("add -am").contains("--also-make");
        assertThat(calls).isEmpty();
    }

    @ParameterizedTest
    @MethodSource("selections")
    void everySelectorSpellingWithAlsoMake_passes(List<String> selection) {
        assertThat(build(withExtra(selection, "-am")).code()).isZero();
        assertThat(build(withExtra(selection, "--also-make")).code()).isZero();
    }

    @Test
    void aWholeReactorBuild_passes() {
        var answer = run("build", List.of("--full-reason", "CI cannot run it"), List.of("verify", "-DskipTests"));

        assertThat(answer.code()).as(answer.err()).isZero();
        assertThat(calls).containsExactly("upload", "submit");
    }

    @Test
    void execIsCheckedToo() {
        assertThat(run("exec", List.of("mvn", "-pl", "x")).code()).isEqualTo(30);
        assertThat(run("exec", List.of("mvn", "-pl", "x", "-am")).code()).isZero();
    }

    static Stream<Arguments> bootstrappedSelections() {
        return Stream.of(Arguments.of("x", List.of("-pl", "x")),
                         Arguments.of("x", List.of("-plx")),
                         Arguments.of("x", List.of("-pl=x")),
                         Arguments.of("x", List.of("--projects", "x")),
                         Arguments.of("x", List.of("--projects=x")),
                         Arguments.of("x,y", List.of("-pl", "x,y")),
                         Arguments.of("x,y", List.of("-pl", "y", "-pl", "x")),
                         Arguments.of("a/x,y", List.of("-f", "v2/pom.xml", "-pl", "a/x")));
    }

    @ParameterizedTest
    @MethodSource("bootstrappedSelections")
    void aSelectionOfBootstrapModulesWithoutAlsoMake_passes(String bootstrap, List<String> selection) {
        var answer = run("build", List.of("--bootstrap", bootstrap), withExtra(selection, "test"));

        assertThat(answer.code()).as(answer.err()).isZero();
        assertThat(calls).containsExactly("upload", "submit");
    }

    static Stream<Arguments> unbootstrappedSelections() {
        return Stream.of(Arguments.of("x", List.of("-pl", "y")),
                         Arguments.of("x", List.of("-pl", "x,y")),
                         Arguments.of("x", List.of("-pl", "x", "-pl", "y")),
                         Arguments.of("x", List.of("-pl", "!x")),
                         Arguments.of("x", List.of("-pl", "x,!y")),
                         Arguments.of("x", List.of("-pl", "-x")),
                         Arguments.of("x", List.of("-pl", "x", "-rf", "x")),
                         Arguments.of("x", List.of("-rf", "x")),
                         Arguments.of("x", List.of("--resume-from=x")),
                         Arguments.of("x", List.of("-pl", "x", "-amd")),
                         Arguments.of("x/y", List.of("-pl", "x")),
                         Arguments.of("x", List.of("-pl", "x/y")));
    }

    @ParameterizedTest
    @MethodSource("unbootstrappedSelections")
    void aSelectionBeyondTheBootstrapModulesWithoutAlsoMake_isStillRefused(String bootstrap, List<String> selection) {
        var answer = run("build", List.of("--bootstrap", bootstrap), withExtra(selection, "test"));

        assertThat(answer.code()).isEqualTo(30);
        assertThat(answer.err()).contains("add -am").contains("--bootstrap");
        assertThat(calls).isEmpty();
    }

    private static List<String> withExtra(List<String> selection, String extra) {
        var all = new ArrayList<String>(selection);

        all.add(extra);
        return all;
    }

    private Cli.Answer build(List<String> command) {
        return run("build", List.of(), command);
    }

    private Cli.Answer run(String kind, List<String> command) {
        return run(kind, List.of(), command);
    }

    private Cli.Answer run(String kind, List<String> flags, List<String> command) {
        var args = new ArrayList<String>(List.of(kind, "--src", "/src", "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4"));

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
                           public Result<String> queue(Option<String> host) {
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
                           public Result<String> log(String ticketId) {
                               throw new AssertionError("a submit reads nothing");
                           }

                           @Override
                           public Result<String> cancel(String ticketId, String lane) {
                               throw new AssertionError("a submit cancels nothing");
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
