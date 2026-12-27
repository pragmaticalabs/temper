package org.pragmatica.temper.v2.cli;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.adapter.ProtocolSubmitCodec;
import org.pragmatica.temper.v2.cli.wait.Reads;
import org.pragmatica.temper.v2.cli.wait.TicketReading;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;

import static org.assertj.core.api.Assertions.assertThat;

/// C-MUTATE-WIRE, the CLI side: `temper mutate --src <dir> --spec <dir>/.temper/mutants.json --repo R --lane L -- <mvn args>` bundles `<base>..HEAD`, uploads it and submits
/// a `mutate` spec whose `mutantIds` are the ids of the definitions file. The definitions travel in the source at the submitted sha (C-S6-DEFS: the driver reads them from the
/// prepared workspace at the fixed path `.temper/mutants.json`), so `--spec` must name exactly that file of `--src`; a commit named by `--sha` carries no bundle and is refused. Every
/// refusal is exit 30 and asks the controller nothing.
class MutateVerbTest {
    private static final String SHA = "0123456789abcdef0123456789abcdef01234567";
    private static final String BLOB = "b".repeat(64);

    @TempDir
    Path directory;

    private String src;
    private String spec;
    private String head;
    private final List<String> calls = new ArrayList<>();
    private final List<String> submitted = new ArrayList<>();

    @BeforeEach
    void definitions() throws Exception {
        var work = Files.createDirectories(directory.resolve("work"));

        src = work.toString();
        spec = work.resolve(".temper/mutants.json").toString();
        write(spec, "{\"mutants\":[{\"id\":\"m1\",\"file\":\"A.java\",\"old_text\":\"a\",\"new_text\":\"b\",\"expect\":[\"RedTest\"]},"
                    + "{\"id\":\"m2\",\"file\":\"B.java\",\"old_text\":\"c\",\"new_text\":\"d\",\"expect\":[\"RedTest\"]}]}");
        head = FixtureRepo.commitAll(work, "with the definitions");
    }

    /// #451: the definitions exist in the working file but the submitted sha does not hold them (the file is ignored, so the tree is clean and the bundle's head lacks it): refused before anything is uploaded, naming the path and the sha.
    @Test
    void definitionsTheSubmittedShaDoesNotHold_areRefusedBeforeAnyTicket_namingThePathAndTheSha() throws Exception {
        var other = Files.createDirectories(directory.resolve("other"));
        var otherSpec = other.resolve(".temper/mutants.json").toString();

        Files.writeString(other.resolve(".gitignore"), ".temper/\n");
        write(otherSpec, Files.readString(Path.of(spec)));
        head = FixtureRepo.commitAll(other, "without the definitions");

        var answer = run("mutate", "--src", other.toString(), "--spec", otherSpec, "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--", "verify");

        assertThat(answer.code()).as(answer.err()).isEqualTo(30);
        assertThat(answer.err()).contains(".temper/mutants.json").contains(head);
        assertThat(calls).as("no upload and no submit: no ticket exists").isEmpty();
        assertThat(submitted).isEmpty();
    }

    /// #451: a sha the local repository does not hold cannot be asked for the file; refused, in a message distinct from an absent file, never passed.
    @Test
    void aShaTheLocalRepositoryDoesNotHold_isRefusedAsUnknown_notPassed() {
        head = SHA;

        var answer = run("mutate", "--src", src, "--spec", spec, "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--", "verify");

        assertThat(answer.code()).as(answer.err()).isEqualTo(30);
        assertThat(answer.err()).contains("not in the local repo").contains(SHA);
        assertThat(calls).isEmpty();
    }

    /// A whole definition, as `MutantDef` reads it.
    private static String definition(String id) {
        return "{\"id\":\"" + id + "\",\"file\":\"A.java\",\"old_text\":\"a\",\"new_text\":\"b\",\"expect\":[\"RedTest\"]}";
    }

    private static void write(String path, String text) throws Exception {
        Files.createDirectories(Path.of(path).getParent());
        Files.writeString(Path.of(path), text);
    }

    @Test
    void mutate_submitsAMutateSpec_whoseMutantIdsAreTheFilesIds() {
        var answer = run("mutate", "--src", src, "--spec", spec, "--repo", "pragmaticalabs/temper", "--lane", "lane-a", "--mem", "8", "--deadline", "30", "--", "verify", "-pl", "v2", "-am");

        assertThat(answer.code()).as(answer.err()).isZero();
        assertThat(calls).containsExactly("upload 3", "submit");

        var body = submittedBody();

        assertThat(body.spec().kind()).isEqualTo("mutate");
        assertThat(body.spec().mutantIds()).containsExactly("m1", "m2");
        assertThat(body.spec().args()).containsExactly("verify", "-pl", "v2", "-am");
        assertThat(body.spec().sha()).isEqualTo(head);
        assertThat(body.source()).isEqualTo(BLOB);
        assertThat(body.spec().memGiB()).isEqualTo(Option.some(8));
        assertThat(body.spec().runDeadlineSeconds()).isEqualTo(Option.some(1800));
    }

    @Test
    void aMutateOfNamedTestsWithoutMem_asksFourGiB() {
        var answer = run("mutate", "--src", src, "--spec", spec, "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--tests", "FooTest", "--", "test");

        assertThat(answer.code()).as(answer.err()).isZero();
        assertThat(submittedBody().spec().memGiB()).isEqualTo(Option.some(4));
    }

    /// #602: a mutate that names no test runs a whole module's suite for every mutant, and one past `test` more than that.
    @Test
    void aMutateOfNoNamedTest_orPastTheTestGoal_mustSayItsMemory() {
        var unnamed = run("mutate", "--src", src, "--spec", spec, "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--", "test");
        var verify = run("mutate", "--src", src, "--spec", spec, "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--tests", "FooTest", "--", "verify");

        assertThat(unnamed.code()).isEqualTo(30);
        assertThat(unnamed.err()).contains("mutate needs --mem <GiB>");
        assertThat(verify.code()).isEqualTo(30);
        assertThat(verify.err()).contains("mutate needs --mem <GiB>");
    }

    @Test
    void aSpecPathThatIsTheSameFileSpelledDifferently_isTheFixedPath() {
        var answer = run("mutate", "--src", src + "/", "--spec", src + "/./.temper/../.temper/mutants.json", "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--", "verify");

        assertThat(answer.code()).as(answer.err()).isZero();
    }

    @Test
    void aSpecFileOutsideTheFixedPathOfTheSource_isUsageNamingThePath_andAsksNothing() throws Exception {
        write(directory.resolve("elsewhere/mutants.json").toString(), "{\"mutants\":[{\"id\":\"m1\"}]}");
        write(directory.resolve("work/mutants.json").toString(), "{\"mutants\":[{\"id\":\"m1\"}]}");

        for (var other : List.of(directory.resolve("elsewhere/mutants.json").toString(), directory.resolve("work/mutants.json").toString())) {
            var answer = run("mutate", "--src", src, "--spec", other, "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--", "verify");

            assertThat(answer.code()).as(other).isEqualTo(30);
            assertThat(answer.err()).as(other).contains(".temper/mutants.json");
        }

        assertThat(calls).isEmpty();
    }

    @Test
    void srcAndShaTogether_areRefusedNamingBoth_andAShaAloneNamesWhy() {
        var both = run("mutate", "--src", src, "--sha", SHA, "--spec", spec, "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--", "verify");

        assertThat(both.code()).isEqualTo(30);
        assertThat(both.err()).contains("--src and --sha together");

        var alone = run("mutate", "--sha", SHA, "--spec", spec, "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--", "verify");

        assertThat(alone.code()).isEqualTo(30);
        assertThat(alone.err()).contains("--sha names a commit with no bundle");
        assertThat(calls).isEmpty();
    }

    /// #524: a mutate builds each phase once, so `--repeat` is refused by name before any upload or ticket (exit 30), not accepted and ignored.
    @Test
    void repeatOnAMutate_isRefusedNamingTheFlag_andAsksNothing() {
        var answer = run("mutate", "--src", src, "--spec", spec, "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--repeat", "5", "--", "verify");

        assertThat(answer.code()).as(answer.err()).isEqualTo(30);
        assertThat(answer.err()).contains("--repeat");
        assertThat(calls).isEmpty();
        assertThat(submitted).isEmpty();
    }

    @Test
    void aMissingFlagOrCommand_isUsageNamingIt_andAsksNothing() {
        assertThat(run("mutate", "--src", src, "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--", "verify").err()).contains("--spec");
        assertThat(run("mutate", "--spec", spec, "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--", "verify").err()).contains("--src");
        assertThat(run("mutate", "--src", src, "--spec", spec, "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--", "verify").err()).contains("--repo");
        assertThat(run("mutate", "--src", src, "--spec", spec, "--repo", "o/r", "--deadline", "30", "--mem", "4", "--", "verify").err()).contains("--lane");
        assertThat(run("mutate", "--src", src, "--spec", spec, "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4").err()).contains("Maven arguments");
        assertThat(run("mutate", "--src", src, "--spec", spec, "--repo", "o/r", "--lane", "lane-a", "--mem", "4", "--", "verify").err()).contains("--deadline");
        assertThat(calls).isEmpty();
    }

    @Test
    void definitionsThatNameNoUsableIds_areRefusedBeforeTheBundleIsUploaded() throws Exception {
        var bad = new String[][]{{"{\"mutants\":[]}", "no mutants"},
                                 {"{\"mutants\":[" + definition("m1") + "," + definition("m1") + "]}", "m1"},
                                 {"{\"mutants\":[" + definition("a b") + "]}", "a b"},
                                 {"{\"mutants\":[{\"file\":\"A.java\",\"old_text\":\"a\",\"new_text\":\"b\",\"expect\":[\"RedTest\"]}]}", "id"},
                                 {"not json", "mutants.json"}};

        for (var row : bad) {
            write(spec, row[0]);

            var answer = run("mutate", "--src", src, "--spec", spec, "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--", "verify");

            assertThat(answer.code()).as(row[0]).isEqualTo(30);
            assertThat(answer.err()).as(row[0]).contains(row[1]);
        }

        Files.delete(Path.of(spec));

        var absent = run("mutate", "--src", src, "--spec", spec, "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--", "verify");

        assertThat(absent.code()).isEqualTo(30);
        assertThat(absent.err()).contains("mutants.json");
        assertThat(calls).as("nothing is uploaded for a run the CLI already knows is wrong").isEmpty();
    }

    @Test
    void buildAndExec_doNotTakeSpec() {
        assertThat(run("build", "--src", src, "--spec", spec, "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--", "verify").err()).contains("unknown flag --spec");
        assertThat(run("exec", "--src", src, "--spec", spec, "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--", "true").err()).contains("unknown flag --spec");
    }

    private SubmitBody submittedBody() {
        assertThat(submitted).hasSize(1);

        return ProtocolJson.mapper().readString(submitted.getFirst(), SubmitBody.class).unwrap();
    }

    private Cli.Answer run(String... args) {
        return Cli.run(List.of(args), Result.success(env()));
    }

    private Env env() {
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
                               throw new AssertionError("a submit reads no log");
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
                               calls.add("upload " + content.length);

                               return Result.success(BLOB);
                           }

                           @Override
                           public Result<String> submit(String body) {
                               calls.add("submit");
                               submitted.add(body);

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
                       WorkingSources.bundling(Sources.Bundle.bundle(head, new byte[]{1, 2, 3})),
                       ProtocolSubmitCodec.PROTOCOL);
    }
}
