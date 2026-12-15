package org.pragmatica.temper.v2.cli;

import java.net.URISyntaxException;
import java.nio.file.Path;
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

/// `-pl` without `-am` is refused at submit when a selected module depends on its own reactor (#372): the verbs `build`, `exec` and
/// `mutate` read the poms of `--src` (fixtures under `reactor/`) after the bundle and before the upload, and a refusal is exit 30
/// that sends nothing. `--tests` exempts nothing; `--allow-pl` and `-am`/`--also-make` pass.
class ReactorCheckTest {
    private static final String HEAD = "0123456789abcdef0123456789abcdef01234567";
    private static final String BLOB = "b".repeat(64);

    private final List<String> calls = new ArrayList<>();
    private final List<String> reads = new ArrayList<>();

    @Test
    void aSelectedModuleThatDependsOnAReactorModule_isRefusedNamingTheModuleTheDependencyAndTheFix() {
        var answer = build("basic", "-pl", "b");

        assertThat(answer.code()).isEqualTo(30);
        assertThat(answer.err()).contains("fx:b").contains("fx:a").contains("add -am").contains("--allow-pl").contains("1.0.0");
        assertThat(calls).isEmpty();
    }

    @Test
    void anAlsoMakeFlagLetsItPass_inBothSpellings() {
        assertThat(build("basic", "-pl", "b", "-am").code()).isZero();
        assertThat(build("basic", "--projects", "b", "--also-make").code()).isZero();
        assertThat(build("basic", "-pl", "b", "-amd").code()).as("-amd builds dependents, not dependencies").isEqualTo(30);
    }

    @Test
    void theOverrideLetsItPass() {
        var answer = run("basic", "build", List.of("--allow-pl"), "-pl", "b");

        assertThat(answer.code()).as(answer.err()).isZero();
        assertThat(calls).containsExactly("upload", "submit");
    }

    @Test
    void aModuleWithoutReactorDependencies_orWithAnExternalOne_passes() {
        assertThat(build("basic", "-pl", "a").code()).isZero();
        assertThat(build("basic", "-pl", "c").code()).isZero();
        assertThat(build("basic", "-pl", "a,c").code()).isZero();
    }

    @Test
    void aDependencyOnTheSameGaAtAReleasedVersion_passes() {
        assertThat(build("released", "-pl", "b").code()).isZero();
    }

    @Test
    void aDependencyOnAModuleSelectedByTheSameSwitch_passes_becauseTheJobsReactorHoldsBoth() {
        assertThat(build("basic", "-pl", "a,b").code()).isZero();
    }

    @Test
    void theSelectorForms_byArtifactId_byGroupAndArtifact_byPathWithDots_andEquals() {
        assertThat(build("basic", "-pl", ":b").code()).isEqualTo(30);
        assertThat(build("basic", "-pl", "fx:b").code()).isEqualTo(30);
        assertThat(build("basic", "-pl", "./b/").code()).isEqualTo(30);
        assertThat(build("basic", "-pl=b").code()).isEqualTo(30);
        assertThat(build("basic", "--projects=b").code()).isEqualTo(30);
        assertThat(build("basic", "-pl", "!b").code()).as("an exclusion selects nothing").isZero();
    }

    @Test
    void aNestedReactor_withAManagedVersionlessDependencyAndARevisionProperty_isRefused() {
        var answer = build("nested", "-pl", "mods/y");

        assertThat(answer.code()).as(answer.err()).isEqualTo(30);
        assertThat(answer.err()).contains("fx:y").contains("fx:x").contains("2.0.0");
        assertThat(build("nested", "-pl", "mods/x").code()).isZero();
        assertThat(build("nested", "-pl", ":y", "-am").code()).isZero();
    }

    @Test
    void noSwitchAtAll_readsNoPom() {
        assertThat(build("basic", "verify").code()).isZero();
        assertThat(reads).isEmpty();
    }

    @Test
    void theTestsFlagExemptsNothing() {
        var answer = run("basic", "build", List.of("--tests", "FooTest"), "-pl", "b");

        assertThat(answer.code()).isEqualTo(30);
        assertThat(calls).isEmpty();
    }

    @Test
    void execAndMutateApplyTheSameRule() {
        var exec = run("basic", "exec", List.of(), "mvn", "-pl", "b");
        var mutate = run("basic", "mutate", List.of("--spec", fixture("basic") + "/.temper/mutants.json"), "-pl", "b");

        assertThat(exec.code()).isEqualTo(30);
        assertThat(exec.err()).startsWith("exec:");
        assertThat(mutate.code()).isEqualTo(30);
        assertThat(mutate.err()).startsWith("mutate:");
        assertThat(calls).isEmpty();
        assertThat(run("basic", "mutate", List.of("--spec", fixture("basic") + "/.temper/mutants.json"), "-pl", "b", "-am").code()).isZero();
    }

    @Test
    void aSourceThatCannotBeRead_saysTheCheckCouldNotBeMade_andTheSubmitProceeds() {
        var answer = build("missing", "-pl", "b");

        assertThat(answer.code()).as(answer.err()).isZero();
        assertThat(answer.err()).contains("the -pl check could not be made");
        assertThat(calls).containsExactly("upload", "submit");
    }

    private Cli.Answer build(String fixture, String... command) {
        return run(fixture, "build", List.of(), command);
    }

    private Cli.Answer run(String fixture, String kind, List<String> extra, String... command) {
        var args = new ArrayList<String>(List.of(kind, "--src", fixture(fixture), "--repo", "o/r", "--lane", "lane-a"));

        args.addAll(extra);
        args.add("--");
        args.addAll(List.of(command));
        calls.clear();
        return Cli.run(args, Result.success(env()));
    }

    private static String fixture(String name) {
        try {
            return Path.of(ReactorCheckTest.class.getResource("/reactor/" + name).toURI()).toString();
        } catch (NullPointerException missing) {
            return "/nonexistent/reactor/" + name;
        } catch (URISyntaxException bad) {
            throw new AssertionError(bad);
        }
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

                           @Override
                           public Result<String> file(String directory, String path) {
                               reads.add(path);

                               return sources.file(directory, path);
                           }
                       },
                       ProtocolSubmitCodec.PROTOCOL);
    }
}
