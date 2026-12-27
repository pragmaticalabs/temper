package org.pragmatica.temper.v2.cli;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.prove.Plan;
import org.pragmatica.temper.v2.cli.prove.ProofSources;
import org.pragmatica.temper.v2.cli.prove.Proving;
import org.pragmatica.temper.v2.cli.prove.adapter.ProveSources;
import org.pragmatica.temper.v2.cli.adapter.ProtocolSubmitCodec;
import org.pragmatica.temper.v2.cli.wait.ReadFailure;
import org.pragmatica.temper.v2.cli.wait.Reads;
import org.pragmatica.temper.v2.cli.wait.TicketReading;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.ManifestResult;
import org.pragmatica.temper.v2.protocol.record.ModuleCount;
import org.pragmatica.temper.v2.protocol.record.Summary;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.FailureKind;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// `temper prove <dir> --check` (temper#553, slice 4b) on an invented git repository and a fake controller list: what is
/// counted, what is not, and the exit code that decides a merge. `lib` is split into six shards; `app` depends on it.
class ProveCheckTest {
    private static final String ROOT = "<project><groupId>g</groupId><artifactId>root</artifactId><version>1</version><modules>"
                                       + "<module>lib</module><module>app</module></modules></project>";
    private static final String SPLITTER = """
            import pathlib, sys
            a = dict(zip(sys.argv[1::2], sys.argv[2::2]))
            n, i = int(a["--shards"]), int(a["--index"])
            here = pathlib.Path(__file__).resolve().parent.parent
            names = sorted(p.stem for p in (here / "lib/src/test/java").rglob("*.java"))
            print(",".join(names[i - 1::n]))
            """;
    private static final String SHARDED = "{\"modules\":{\"lib\":{\"shards\":6,\"splitter\":\"tools/split.py\",\"goal\":\"test\"}}}";

    @TempDir
    Path repo;

    private final ProofSources proofs = ProveSources.proveSources(Duration.ofSeconds(5));
    private final List<Duration> sleeps = new ArrayList<>();
    private final List<String> lanes = new ArrayList<>();
    private Proving proving;
    private List<Plan.Required> jobs;
    private int issued;

    @BeforeEach
    void changedRepository() throws IOException, InterruptedException {
        git("init", "-b", "main");
        git("remote", "add", "origin", "git@github.com:acme/tool.git");
        write(".temper/prove.json", SHARDED);
        write("tools/split.py", SPLITTER);
        write("pom.xml", ROOT);
        write("lib/pom.xml", pom("lib", ""));
        write("app/pom.xml", pom("app", "<dependencies><dependency><groupId>g</groupId><artifactId>lib</artifactId>"
                                        + "<version>1</version></dependency></dependencies>"));

        for (var name : List.of("ATest", "BTest", "CTest", "DTest", "ETest", "FTest")) {
            testClass("lib", name);
        }

        testClass("app", "AppTest");
        commit();
        git("switch", "-c", "work");
        write("lib/src/main/java/L.java", "class L {}");
        commit();
        proving = proofs.read(repo.toString(), "main", "HEAD").unwrap();
        jobs = proving.plan().required();
        assertThat(jobs).hasSizeGreaterThanOrEqualTo(7);
    }

    @Test
    void everyJobPassed_isPassed() {
        var answer = check(body(passedAll()));

        assertThat(answer.code()).as(answer.out() + answer.err()).isZero();
        assertThat(answer.out()).endsWith("PASSED " + proving.commit() + "\n");
        assertThat(lanes).containsExactly("prove-" + proving.commit());
        assertThat(sleeps).isEmpty();
    }

    @Test
    void oneShardNeverSent_isUndecided_andNamed() {
        var rows = passedAll();
        rows.remove(rows.size() - 1);
        var answer = check(body(rows), body(rows));

        assertThat(answer.code()).as(answer.out() + answer.err()).isEqualTo(20);
        assertThat(answer.out()).contains("NOT SENT").endsWith("UNDECIDED " + proving.commit() + "\n");
        assertThat(sleeps).containsExactly(Duration.ofSeconds(10));
        assertThat(lanes).hasSize(2);
    }

    @Test
    void aGroupNobodySubmittedTo_isUndecided() {
        var answer = check("[]", "[]");

        assertThat(answer.code()).isEqualTo(20);
        assertThat(answer.out()).contains("NOT SENT");
    }

    @Test
    void absentAtFirst_passedOnTheSecondRead_isPassed() {
        var rows = passedAll();
        var all = body(rows);
        rows.remove(0);
        var answer = check(body(rows), all);

        assertThat(answer.code()).as(answer.out() + answer.err()).isZero();
        assertThat(sleeps).containsExactly(Duration.ofSeconds(10));
    }

    @Test
    void runsOfAnotherCommit_aMutantRun_andSkippedTests_areNotCounted() {
        var first = jobs.getFirst();
        var parent = row(spec(first, proving.branchPoint(), List.of()), record(first, Set.of()), "PASSED");
        var mutant = row(spec(first, proving.commit(), List.of()).replace("\"kind\":\"build\"", "\"kind\":\"mutate\""),
                         record(first, Set.of()),
                         "PASSED");
        var skipped = row(spec(first, proving.commit(), List.of("-DskipTests")), record(first, Set.of()), "PASSED");
        var rows = passedAll();
        rows.remove(0);
        rows.addAll(List.of(parent, mutant, skipped));
        var answer = check(body(rows), body(rows));

        assertThat(answer.code()).as(answer.out() + answer.err()).isEqualTo(20);
        assertThat(answer.out()).contains("not counted", "another commit", "mutate", "arguments");
    }

    @Test
    void aFailedTest_inABuildThatNoJobAsksFor_isFailed_andSaysSo() {
        var rows = passedAll();
        var first = jobs.getFirst();
        rows.add(row(spec(first, proving.commit(), List.of("-DskipTests")), failedRecord(first), Verdict.Failed.failed(FailureKind.TESTS).text()));
        var answer = check(body(rows));

        assertThat(answer.code()).as(answer.out() + answer.err()).isEqualTo(10);
        assertThat(answer.out()).contains("t%011d: fails the commit".formatted(issued)).doesNotContain("not counted");
    }

    @Test
    void aFailedTest_submittedUnderAnotherSpellingOfTheRepository_isFailed() {
        var rows = passedAll();
        var first = jobs.getFirst();
        rows.add(row(spec(first, proving.commit(), List.of("-DskipTests")).replace("acme/tool", "Acme/Tool"),
                     failedRecord(first),
                     Verdict.Failed.failed(FailureKind.TESTS).text()));
        assertThat(rows.getLast()).contains("Acme/Tool");
        var answer = check(body(rows));

        assertThat(answer.code()).as(answer.out() + answer.err()).isEqualTo(10);
        assertThat(answer.out()).doesNotContain("another repository", "not counted");
    }

    @Test
    void anUnfinishedBuild_thatNoJobAsksFor_holdsTheVerdictOpen_andSaysSo() {
        var rows = passedAll();
        rows.add("{\"id\":\"t000000000fd\",\"state\":\"RUNNING\",\"submitted_at\":\"2026-12-02T10:00:00Z\",\"spec\":%s}"
                         .formatted(spec(jobs.getFirst(), proving.commit(), List.of("-DskipTests"))));
        var answer = check(body(rows));

        assertThat(answer.code()).as(answer.out() + answer.err()).isEqualTo(20);
        assertThat(answer.out()).contains("t000000000fd: holds the verdict open").doesNotContain("not counted");
        assertThat(sleeps).isEmpty();
    }

    @Test
    void aRedRun_andALaterGreenOne_isFailed() {
        var rows = passedAll();
        var first = jobs.getFirst();
        rows.add(0, row(spec(first, proving.commit(), List.of()), failedRecord(first), Verdict.Failed.failed(FailureKind.RC).text(), "2026-12-01T09:00:00Z"));
        var answer = check(body(rows));

        assertThat(answer.code()).as(answer.out() + answer.err()).isEqualTo(10);
        assertThat(answer.out()).endsWith("FAILED " + proving.commit() + "\n");
    }

    @Test
    void aPassedRunWhoseRecordLacksACountedClass_isUndecided_andNamesIt() {
        var rows = passedAll();
        var first = jobs.getFirst();
        var missing = first.counted().values().stream().flatMap(List::stream).findFirst().orElseThrow();
        rows.set(0, row(spec(first, proving.commit(), List.of()), record(first, Set.of(missing)), "PASSED"));
        var answer = check(body(rows));

        assertThat(answer.code()).as(answer.out() + answer.err()).isEqualTo(20);
        assertThat(answer.out()).contains(missing);
    }

    @Test
    void aRowThatDoesNotDecode_besideAPassedOne_isUndecided() {
        var rows = passedAll();
        rows.add("{\"id\":\"t000000000ff\",\"submitted_at\":\"2026-12-02T09:00:00Z\",\"verdict\":\"NONSENSE\"}");
        var answer = check(body(rows));

        assertThat(answer.code()).as(answer.out() + answer.err()).isEqualTo(20);
        assertThat(answer.out()).contains("t000000000ff could not be read");
    }

    @Test
    void aRowTheControllerCannotDecode_isUndecided() {
        var rows = passedAll();
        rows.add("{\"id\":\"t000000000fe\",\"state\":\"UNREADABLE\",\"submitted_at\":\"2026-12-02T09:00:00Z\"}");

        var answer = check(body(rows));

        assertThat(answer.code()).as(answer.out() + answer.err()).isEqualTo(20);
        assertThat(answer.out()).contains("t000000000fe could not be read");
    }

    @Test
    void aRowWithoutASubmissionTime_isUndecided() {
        var rows = passedAll();
        rows.set(0, rows.getFirst().replaceFirst("\"submitted_at\":\"[^\"]*\",", ""));
        assertThat(rows.getFirst()).as("the record keeps its own").contains("\"submitted_at\"");

        var answer = check(body(rows));

        assertThat(answer.code()).as(answer.out() + answer.err()).isEqualTo(20);
        assertThat(answer.out()).contains("could not be read");
    }

    @Test
    void aPassedRowWhoseRecordLacksTheFindingsAbsentKey_isUndecided() {
        var rows = passedAll();
        var whole = rows.getFirst();
        var lacking = whole.replace("\"findings_absent\":null,", "").replace(",\"findings_absent\":null", "");
        assertThat(lacking).isNotEqualTo(whole).doesNotContain("findings_absent");
        rows.set(0, lacking);

        var answer = check(body(rows));

        assertThat(answer.code()).as(answer.out() + answer.err()).isEqualTo(20);
        assertThat(answer.out()).contains("could not be read");
    }

    @Test
    void aRunLostForTheHostsMemory_isUndecided_withARepeat_thatAReplacementHasSpent() {
        var rows = passedAll();
        var first = jobs.getFirst();
        var verdict = Verdict.Lost.lost(LostReason.HOST_OOM).text();
        var lost = row(spec(first, proving.commit(), List.of()), record(first, Set.of()), verdict);
        rows.set(0, lost);
        var once = check(body(rows));

        rows.set(0, lost.replace("\"state\"", "\"original\":\"t00000000000\",\"state\""));
        var spent = check(body(rows));

        assertThat(once.code()).as(once.out() + once.err()).isEqualTo(20);
        assertThat(once.out()).contains("a repeat is possible");
        assertThat(spent.code()).isEqualTo(20);
        assertThat(spent.out()).contains("replaces t00000000000").doesNotContain("a repeat is possible");
    }

    @Test
    void aPassedRowWithoutASpec_neverMakesAJobPassed() {
        var rows = passedAll();
        rows.remove(0);
        rows.add(row("null", record(jobs.getFirst(), Set.of()), "PASSED"));

        assertThat(check(body(rows)).code()).isEqualTo(20);
    }

    @Test
    void aBodyThatIsNoArray_exitsWithNoVerdictCode() {
        var answer = check("{}");

        assertThat(answer.code()).isNotIn(0, 10, 20);
        assertThat(answer.out()).doesNotContain("PASSED");
    }

    @Test
    void anUnreachableController_andARefusedKey_exitWithNoVerdictCode() {
        for (var failure : List.of(ReadFailure.Unreachable.unreachable(503, "down"), ReadFailure.Auth.auth(401, "no"))) {
            var answer = run(env(_ -> failure.result()), "--check", "--base", "main");

            assertThat(answer.code()).isNotIn(0, 10, 20);
        }
    }

    @Test
    void aBaseModuleThatMoved_isListed_andChangesNothing() throws IOException, InterruptedException {
        git("switch", "main");
        write("lib/src/main/java/Moved.java", "class Moved {}");
        commit();
        git("switch", "work");
        var answer = check(body(passedAll()));

        assertThat(answer.code()).as(answer.out() + answer.err()).isZero();
        assertThat(answer.out()).contains("moved since the branch point").contains("lib");
    }

    @Test
    void checkWithPlan_orNeither_isRefused() {
        assertThat(run(env(_ -> Result.success("[]")), "--check", "--plan", "--base", "main").code()).isEqualTo(2);
        assertThat(run(env(_ -> Result.success("[]")), "--base", "main").code()).isEqualTo(2);
    }

    @Test
    void plan_needsNoController() {
        var answer = run(env(_ -> ReadFailure.Unreachable.unreachable(503, "down").result()), "--plan", "--base", "main");

        assertThat(answer.code()).as(answer.err()).isZero();
        assertThat(answer.out()).contains("job 1");
        assertThat(lanes).isEmpty();
    }

    // ---- the fake controller

    private interface Lanes {
        Result<String> read(String lane);
    }

    private Cli.Answer check(String... bodies) {
        var served = new ArrayList<>(List.of(bodies));

        return run(env(_ -> Result.success(served.removeFirst())), "--check", "--base", "main");
    }

    private Cli.Answer run(Env env, String... flags) {
        var args = Stream.concat(Stream.of("prove", repo.toString()), Stream.of(flags)).toList();

        return Cli.run(args, Result.success(env), Fallback.NONE, proofs);
    }

    private Env env(Lanes served) {
        return Env.env(new Listing(served),
                       new Reads() {
                           @Override
                           public Result<TicketReading> ticket(String ticketId) {
                               throw new AssertionError("--check never polls");
                           }

                           @Override
                           public Result<List<String>> alarms() {
                               throw new AssertionError("--check never polls");
                           }
                       },
                       () -> Instant.parse("2026-12-05T10:00:00Z"),
                       duration -> {
                           sleeps.add(duration);
                           return Unit.unit();
                       },
                       Option::none,
                       (_, _) -> {
                           throw new AssertionError("--check writes nothing");
                       },
                       (_, _) -> {
                           throw new AssertionError("--check bundles nothing");
                       },
                       ProtocolSubmitCodec.PROTOCOL);
    }

    private final class Listing implements Wire {
        private final Lanes served;

        private Listing(Lanes served) {
            this.served = served;
        }

        @Override
        public Result<String> lane(String lane) {
            lanes.add(lane);
            return served.read(lane);
        }

        @Override
        public Result<String> show(String id) {
            throw new AssertionError("--check reads the group");
        }

        @Override
        public Result<String> queue(Option<String> host, Option<String> state, Option<String> since) {
            throw new AssertionError("--check reads the group");
        }

        @Override
        public Result<String> hosts() {
            throw new AssertionError("--check reads the group");
        }

        @Override
        public Result<String> alarmsServed() {
            throw new AssertionError("--check reads the group");
        }

        @Override
        public Result<String> reports(String ticketId) {
            throw new AssertionError("no reports are read here");
        }

        @Override
        public Result<String> log(String id) {
            throw new AssertionError("--check reads the group");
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
        public Result<String> cancel(String id, String lane) {
            throw new AssertionError("--check sends nothing");
        }

        @Override
        public Result<String> upload(byte[] bundle) {
            throw new AssertionError("--check sends nothing");
        }

        @Override
        public Result<String> submit(String body) {
            throw new AssertionError("--check sends nothing");
        }
    }

    // ---- rows

    private List<String> passedAll() {
        return jobs.stream()
                   .map(job -> row(spec(job, proving.commit(), List.of()), record(job, Set.of()), "PASSED"))
                   .collect(Collectors.toCollection(ArrayList::new));
    }

    private static String body(List<String> rows) {
        return "[" + String.join(",", rows) + "]";
    }

    private String row(String spec, String record, String verdict) {
        return row(spec, record, verdict, "2026-12-02T10:00:00Z");
    }

    private String row(String spec, String record, String verdict, String at) {
        return "{\"id\":\"t%011d\",\"state\":\"SEALED\",\"submitted_at\":\"%s\",\"spec\":%s,\"record\":%s,\"verdict\":\"%s\"}"
                .formatted(++issued, at, spec, record, verdict);
    }

    private static String spec(Plan.Required required, String sha, List<String> extra) {
        var job = required.job();
        var submitted = Stream.of(Stream.of("--mem", Integer.toString(job.memoryGiB()),
                                            "--deadline", Integer.toString(job.limitMinutes())),
                                  job.arguments().stream(),
                                  extra.stream())
                              .flatMap(words -> words)
                              .toList();
        var raw = SubmitVerbs.buildSpec(submitted, "acme/tool", sha).unwrap();

        return ProtocolJson.mapper().writeAsString(raw).unwrap();
    }

    private static String record(Plan.Required required, Set<String> missing) {
        return record(required, missing, 0);
    }

    private static String failedRecord(Plan.Required required) {
        return record(required, Set.of(), 1);
    }

    private static String record(Plan.Required required, Set<String> missing, int failed) {
        var at = UtcInstant.utcInstant("2026-12-02T10:00:00Z").unwrap();
        var reported = required.counted()
                               .values()
                               .stream()
                               .flatMap(List::stream)
                               .filter(name -> !missing.contains(name))
                               .collect(Collectors.toSet());
        // another class is reported, so the manifest is there and lacks exactly the missing names
        if (!missing.isEmpty()) {
            reported.add("OtherTest");
        }
        var modules = required.counted()
                              .keySet()
                              .stream()
                              .map(module -> ModuleCount.moduleCount(module.isEmpty() ? "." : module, "surefire", 2, failed, 0))
                              .toList();
        var manifest = reported.isEmpty()
                       ? ManifestResult.unspecified()
                       : ManifestResult.manifestResult(reported, reported);
        var counts = Counts.counts(Counts.PluginCount.pluginCount(2 * modules.size(), failed * modules.size()),
                                   Counts.PluginCount.pluginCount(0, 0));
        var record = TicketRecord.ticketRecord(TicketId.ticketId("t00000000001").unwrap(),
                                               Option.<Spec> none(),
                                               "host-1",
                                               1,
                                               "agent-1",
                                               at,
                                               Option.some(at),
                                               Option.some(at),
                                               Option.some(at),
                                               Option.none(),
                                               Exit.Exited.exited(failed),
                                               Option.some(failed),
                                               false,
                                               WindowKills.NONE,
                                               WindowDeltas.quiet(),
                                               counts,
                                               manifest,
                                               Summary.summary(List.of(), "", modules, List.of()),
                                               Option.none(),
                                               Option.none(),
                                               Option.none(),
                                               Option.none(),
                                               Option.none(),
                                               Option.none(),
                                               Option.none(),
                                               Option.none(),
                                               Option.none())
                                 .unwrap();

        return ProtocolJson.mapper().writeAsString(record).unwrap();
    }

    // ---- the repository

    private static String pom(String artifact, String body) {
        return "<project><groupId>g</groupId><artifactId>" + artifact + "</artifactId><version>1</version>" + body + "</project>";
    }

    private void testClass(String module, String name) throws IOException {
        write(module + "/src/test/java/" + name + ".java", "class " + name + " {\n    @Test\n    void t() {}\n}\n");
    }

    private void write(String path, String text) throws IOException {
        var file = repo.resolve(path);

        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    private void commit() throws IOException, InterruptedException {
        git("add", "-A");
        git("commit", "-m", "change");
    }

    private void git(String... words) throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of("git",
                                              "-c", "user.name=t",
                                              "-c", "user.email=t@t",
                                              "-c", "gc.auto=0",
                                              "-c", "maintenance.auto=false",
                                              "-c", "gc.autoDetach=false", "-c", "commit.gpgsign=false"));
        command.addAll(List.of(words));
        var builder = new ProcessBuilder(command).directory(repo.toFile()).redirectErrorStream(true);

        builder.environment().keySet().removeIf(name -> name.startsWith("GIT_"));
        var process = builder.start();
        var output = new String(process.getInputStream().readAllBytes());

        assertThat(process.waitFor()).as(output).isZero();
    }
}
