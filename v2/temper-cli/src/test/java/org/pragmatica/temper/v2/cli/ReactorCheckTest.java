package org.pragmatica.temper.v2.cli;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.adapter.GitSources;
import org.pragmatica.temper.v2.cli.prove.ModulePaths;
import org.pragmatica.temper.v2.cli.adapter.ProtocolSubmitCodec;
import org.pragmatica.temper.v2.cli.prove.Upstream;
import org.pragmatica.temper.v2.cli.prove.adapter.PomXml;
import org.pragmatica.temper.v2.cli.wait.Reads;
import org.pragmatica.temper.v2.cli.wait.TicketReading;

import static org.assertj.core.api.Assertions.assertThat;

/// A project selection without `-am` is refused at submit (#372, C-372b): an argv check, no pom read. Every selector spelling without
/// `-am`/`--also-make` is exit 30 that sends nothing; with either present, or with no selector at all, the submit goes through.
class ReactorCheckTest {
    private static final String HEAD = "0123456789abcdef0123456789abcdef01234567";
    private static final String BLOB = "b".repeat(64);

    private final List<String> calls = new ArrayList<>();
    private Map<String, String> poms = Map.of();
    private Option<ModulePaths.Outside> outside = Option.none();

    /// `app` depends on `lib`, `top` on `app`; `tool` depends on nothing.
    private static Map<String, String> reactor() {
        return Map.of("pom.xml", pom("root", "<modules><module>lib</module><module>app</module><module>top</module><module>tool</module></modules>"),
                      "lib/pom.xml", child("lib", ""),
                      "app/pom.xml", child("app", "lib"),
                      "top/pom.xml", child("top", "app"),
                      "tool/pom.xml", child("tool", ""));
    }

    private static String pom(String artifact, String body) {
        return "<project><groupId>g</groupId><artifactId>" + artifact + "</artifactId><version>1</version>" + body + "</project>";
    }

    private static String child(String artifact, String dependency) {
        var parent = "<parent><groupId>g</groupId><artifactId>root</artifactId><version>1</version></parent>";

        return pom(artifact,
                   parent + (dependency.isEmpty()
                             ? ""
                             : "<dependencies><dependency><groupId>g</groupId><artifactId>" + dependency
                               + "</artifactId></dependency></dependencies>"));
    }

    static Stream<Arguments> lacking() {
        return Stream.of(Arguments.of(List.of("-pl", "app"), "lib"),
                         Arguments.of(List.of("-pl", "top,app"), "lib"),
                         Arguments.of(List.of("-pl", "top"), "app"),
                         Arguments.of(List.of("-pl", "top", "-pl", "lib"), "app"));
    }

    @ParameterizedTest
    @MethodSource("lacking")
    void aSelectionThatLacksAnUpstreamModule_isRefusedNamingIt(List<String> selection, String missing) {
        poms = reactor();

        var answer = build(withExtra(selection, "test"));

        assertThat(answer.code()).isEqualTo(30);
        assertThat(answer.err()).contains("add -am").contains("neither -pl nor --bootstrap").contains(" " + missing + ",");
        assertThat(calls).isEmpty();
    }

    @Test
    void aBootstrapListThatLacksAnUpstreamModule_isRefusedNamingIt() {
        poms = reactor();

        var answer = run("build", List.of("--bootstrap", "lib"), withExtra(List.of("-pl", "top"), "test"));

        assertThat(answer.code()).isEqualTo(30);
        assertThat(answer.err()).contains(" app,");
        assertThat(calls).isEmpty();
    }

    static Stream<Arguments> complete() {
        return Stream.of(Arguments.of(List.of(), List.of("-pl", "tool")),
                         Arguments.of(List.of(), List.of("-pl", "lib,app")),
                         Arguments.of(List.of(), List.of("-f", "pom.xml", "-pl", "tool")),
                         Arguments.of(List.of("--bootstrap", "app"), List.of("-pl", "top")),
                         Arguments.of(List.of("--bootstrap", "lib"), List.of("-pl", "app,top")),
                         Arguments.of(List.of("--bootstrap", "lib"), List.of("-pl", "tool")));
    }

    @ParameterizedTest
    @MethodSource("complete")
    void aSelectionWhoseUpstreamIsSelectedOrBootstrapped_passes(List<String> flags, List<String> selection) {
        poms = reactor();

        var answer = run("build", flags, withExtra(selection, "test"));

        assertThat(answer.code()).as(answer.err()).isZero();
        assertThat(calls).containsExactly("upload", "submit");
    }

    static Stream<Arguments> uncertain() {
        return Stream.of(List.of("-pl", "nope"),
                         List.of("-pl", "tool,"),
                         List.of("-pl", ":tool"),
                         List.of("-pl", "!lib"),
                         List.of("-f", "v2/pom.xml", "-pl", "tool"),
                         List.of("-pl", "tool", "-amd"),
                         List.of("-pl", "tool", "-rf", "tool"),
                         List.of("-pl", "tool", "--nonsense"))
                     .map(Arguments::of);
    }

    @ParameterizedTest
    @MethodSource("uncertain")
    void anUncertainGraph_keepsTheStrictRule(List<String> selection) {
        poms = reactor();

        var answer = build(withExtra(selection, "test"));

        assertThat(answer.code()).isEqualTo(30);
        assertThat(answer.err()).contains("add -am");
        assertThat(calls).isEmpty();
    }

    @Test
    void unreadablePoms_keepTheStrictRule() {
        poms = Map.of("pom.xml", "<project>");

        assertThat(build(List.of("-pl", "tool", "test")).code()).isEqualTo(30);
        assertThat(calls).isEmpty();
    }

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

    @Test
    void aSubmitAsksTheReactorOfTheCommit_andTheAlsoMakeHintDoesNotComeFirst() {
        outside = Option.some(ModulePaths.Outside.outside("x", "x"));

        var answer = build(List.of("-pl", "x", "test"));

        assertThat(answer.code()).isEqualTo(30);
        assertThat(answer.err()).contains("outside the reactor at " + HEAD).doesNotContain("-am");
        assertThat(calls).doesNotContain("submit", "upload");
    }

    @Test
    void thePomsAreThoseOfTheSubmittedCommit(@TempDir Path directory) throws IOException, InterruptedException {
        for (var file : reactor().entrySet()) {
            Files.createDirectories(directory.resolve(file.getKey()).getParent());
            Files.writeString(directory.resolve(file.getKey()), file.getValue());
        }
        git(directory, "init", "-q");
        git(directory, "add", ".");
        git(directory, "-c", "user.name=t", "-c", "user.email=t@example.invalid", "commit", "-qm", "c");
        Files.writeString(directory.resolve("app/pom.xml"), child("app", ""));

        var missing = GitSources.GIT.missingUpstream(directory.toString(), "HEAD", List.of("app"), List.of());

        assertThat(missing.unwrap()).isEqualTo(Option.some("lib"));
    }

    private static void git(Path directory, String... command) throws IOException, InterruptedException {
        var process = new ProcessBuilder(Stream.concat(Stream.of("git", "-C", directory.toString(), "-c", "gc.auto=0", "-c", "maintenance.auto=false",
                                                                  "-c", "gc.autoDetach=false"),
                                                        Stream.of(command)).toList()).inheritIO();
        process.environment().keySet().removeIf(name -> name.startsWith("GIT_"));

        assertThat(process.start().waitFor()).isZero();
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

                           @Override
                           public Result<Option<ModulePaths.Outside>> outsideReactor(String directory, String sha, String root, List<String> paths) {
                               assertThat(sha).isEqualTo(HEAD);
                               return Result.success(outside);
                           }

                           @Override
                           public Result<Option<String>> missingUpstream(String directory,
                                                                         String sha,
                                                                         List<String> selected,
                                                                         List<String> installed) {
                               assertThat(sha).isEqualTo(HEAD);
                               return Upstream.missing(poms, PomXml.pomXml(), selected, installed);
                           }
                       },
                       ProtocolSubmitCodec.PROTOCOL);
    }
}
