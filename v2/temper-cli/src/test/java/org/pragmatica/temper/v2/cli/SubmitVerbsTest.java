package org.pragmatica.temper.v2.cli;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.cli.adapter.GitSources;
import org.pragmatica.temper.v2.cli.adapter.ProtocolSubmitCodec;
import org.pragmatica.temper.v2.cli.wait.Parent;
import org.pragmatica.temper.v2.cli.wait.Reads;
import org.pragmatica.temper.v2.cli.wait.TicketReading;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.verdict.FailureKind;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;

/// The source bundle WP on the CLI side (TK2, D:1119-1121): `build` and `exec` bundle `<base>..HEAD` of `--src`, upload it, and submit a
/// spec that names the HEAD sha and the uploaded blob; a bundle above 64 MiB is refused before any byte is uploaded. Every
/// refusal is exit 30 and asks the controller nothing.
class SubmitVerbsTest {
    private static final String HEAD = "0123456789abcdef0123456789abcdef01234567";
    private static final String BLOB = "b".repeat(64);
    private static final int CAP = 64 << 20;
    private static final Instant T0 = Instant.parse("2026-12-05T10:00:00Z");

    @TempDir
    Path directory;

    private Sources realSources;
    private final List<String> calls = new ArrayList<>();
    private final List<Option<Verdict>> readings = new ArrayList<>();
    private Instant now = T0;
    private Result<String> undrained = Result.success("ACTIVE");
    private final List<String> bundled = new ArrayList<>();
    private final List<String> submitted = new ArrayList<>();
    private final List<String> held = new ArrayList<>();
    private Result<Sources.Bundle> bundle = Result.success(Sources.Bundle.bundle(HEAD, new byte[]{1, 2, 3}));
    private Result<String> uploadAnswer = Result.success(BLOB);
    private Result<String> submitAnswer = Result.success("{\"id\":\"t-9\",\"dedup\":false,\"text\":\"ticket t-9\"}");

    @Test
    void withWait_theAnswerIsTheTicketAndItsResult_withinSecondsOfTheEnd() {
        readings.addAll(List.of(Option.none(), Option.none(), Option.some(Verdict.Failed.failed(FailureKind.TESTS))));

        var answer = waiting("30");

        assertThat(answer.code()).isEqualTo(10);
        assertThat(answer.out()).startsWith("ticket t-9\n").contains("(exit 10)").contains("t-9 failed tests");
        assertThat(calls).containsExactly("upload 3", "submit", "said ticket t-9", "read t-9@0", "read t-9@3", "read t-9@6");
    }

    /// The notes of the submit are said once, before the first read: at the end they are too late to act on.
    @Test
    void withWait_theRunTimeNoteIsSaidBeforeTheWait_andNotAgainAfterIt() {
        submitAnswer = Result.success(answerWithUsualRun(4_260, false));
        readings.add(Option.some(Verdict.Passed.passed()));

        var answer = waiting("30");

        assertThat(calls).containsExactly("upload 3",
                                          "submit",
                                          "said ticket t-9\nrun time: the last runs of this shape took 71 min (median); --deadline is 90 min",
                                          "read t-9@0");
        assertThat(answer.err()).doesNotContain("run time");
    }

    /// The check runs on the builder itself and afresh: a pass another builder left says nothing about this one.
    @Test
    void aBuilder_isOpenedOnlyAfterABuildOnItPassed() {
        readings.add(Option.some(Verdict.Passed.passed()));

        var answer = opening("--wait", "30");

        assertThat(answer.code()).as(answer.err()).isZero();
        assertThat(answer.out()).endsWith("builder-1 passed its check and takes jobs now\n");
        assertThat(calls).endsWith("read t-9@0", "undrain builder-1 ours");
        assertThat(submittedBody().pin()).isEqualTo(Option.some("builder-1"));
        assertThat(submittedBody().spec().fresh()).isTrue();
    }

    @Test
    void aBuilder_whoseCheckDidNotPass_staysClosed() {
        readings.add(Option.none());

        var answer = opening("--wait", "2");

        assertThat(answer.code()).isEqualTo(20);
        assertThat(answer.err()).endsWith("builder-1 stays as it was: no build is known to have passed on it\n");
        assertThat(calls).noneMatch(call -> call.startsWith("undrain"));
    }

    @Test
    void openingABuilder_withoutWaiting_isRefused_andNothingIsSent() {
        assertThat(opening().code()).isEqualTo(30);
        assertThat(calls).isEmpty();
    }

    /// Only a pass opens: every other end of the check keeps the builder closed, whatever its exit code is.
    @Test
    void aBuilder_whoseCheckEndedOtherwise_staysClosed() {
        for (var verdict : List.of(Verdict.Failed.failed(FailureKind.TESTS), Verdict.Cancelled.cancelled(), Verdict.Expired.expired(), Verdict.Empty.empty(),
                                   Verdict.Undecided.undecided(), Verdict.Lost.lost(LostReason.values()[0]))) {
            calls.clear();
            readings.clear();
            readings.add(Option.some(verdict));

            var answer = opening("--wait", "30");

            assertThat(answer.code()).as(verdict.toString()).isNotZero();
            assertThat(calls).as(verdict.toString()).anyMatch(call -> call.startsWith("read")).noneMatch(call -> call.startsWith("undrain"));
        }
    }

    /// `--wait` that is another flag's value waits for nothing: the submit's own 0 must not open the builder.
    @Test
    void openingABuilder_withWaitAsAnotherFlagsValue_isRefused_andNothingIsSent() {
        assertThat(opening("--mem-reason", "--wait").code()).isEqualTo(30);
        assertThat(calls).isEmpty();
    }

    @Test
    void aBuilder_thatPassedButCouldNotBeOpened_keepsTheResultOfTheCheck() {
        readings.add(Option.some(Verdict.Passed.passed()));
        undrained = Refusal.usage("the controller says no").result();

        var answer = opening("--wait", "30");

        assertThat(answer.code()).isEqualTo(30);
        assertThat(answer.out()).startsWith("ticket t-9\n").contains("(exit 0)").doesNotContain("takes jobs now");
        assertThat(answer.err()).contains("builder-1 passed its check but is not known to be open: the controller says no");
    }

    private Cli.Answer opening(String... wait) {
        var words = new ArrayList<>(List.of("builder", "open", "builder-1"));

        words.addAll(List.of(wait));
        words.addAll(List.of("--src", "work", "--repo", "o/r", "--lane", "lane-a", "--mem", "4", "--tests", "FooTest", "--deadline", "15", "--", "test", "-pl", "v2", "-am"));
        return Cli.run(words, Result.success(env().withBuilders(new Builders() {
            @Override
            public Result<String> address() {
                throw new AssertionError("opening a builder tells it no address");
            }

            @Override
            public Result<String> enrolCode(String builder, String cause) {
                throw new AssertionError("opening a builder makes no code");
            }

            @Override
            public Result<String> undrain(String builder, String cause) {
                calls.add("undrain " + builder + " " + cause);

                return undrained;
            }
        })));
    }

    /// A job's words describe a build; whether anybody waits for it is not one of them.
    @Test
    void theWordsOfAJob_doNotTakeWait() {
        var words = List.of("--mem", "4", "--deadline", "30", "--wait", "5", "--", "test", "-pl", "lib");

        String answer = SubmitVerbs.buildSpec(words, "acme/tool", "a".repeat(40)).fold(cause -> cause.message(), spec -> "taken: " + spec);

        assertThat(answer).contains("unknown flag --wait");
    }

    @Test
    void withWait_aRefusedSubmitWaitsForNothing() {
        submitAnswer = Refusal.usage("no such repository").result();

        assertThat(waiting("30").code()).isEqualTo(30);
        assertThat(calls).containsExactly("upload 3", "submit");
    }

    @Test
    void withWait_aPassedBuildExits0_andOneStillRunningAtTheLimitExits20() {
        readings.add(Option.some(Verdict.Passed.passed()));
        assertThat(waiting("30").code()).isZero();

        readings.set(0, Option.none());
        assertThat(waiting("2").code()).isEqualTo(20);
        assertThat(Duration.between(T0, now)).isEqualTo(Duration.ofMinutes(2));
    }

    @Test
    void aWrongWait_isRefusedBeforeAnythingIsSent() {
        assertThat(waiting("soon").code()).isEqualTo(30);
        assertThat(waiting("0").code()).isEqualTo(30);
        assertThat(calls).isEmpty();
    }

    private Cli.Answer waiting(String minutes) {
        return run("build", "--src", "work", "--repo", "pragmaticalabs/temper", "--lane", "lane-a", "--mem", "8", "--mem-reason", "needs 8",
                   "--tests", "FooTest", "--deadline", "15", "--wait", minutes, "--", "test", "-pl", "v2", "-am");
    }

    @Test
    void build_bundlesUploadsThenSubmitsASpecNamingTheHeadAndTheBlob() {
        var answer = run("build", "--src", "work", "--repo", "pragmaticalabs/temper", "--lane", "lane-a", "--mem", "8", "--mem-reason", "needs 8",
                         "--tests", "FooTest#bar,BazTest", "--net", "isolated", "--deadline", "15", "--host", "cloudbb-11",
                         "--", "test", "-pl", "v2", "-am");

        assertThat(answer.code()).as(answer.err()).isZero();
        assertThat(answer.out()).isEqualTo("ticket t-9\n");
        assertThat(calls).containsExactly("upload 3", "submit");
        assertThat(bundled).containsExactly("work|origin/main");

        var body = submittedBody();

        assertThat(body.lane()).isEqualTo("lane-a");
        assertThat(body.source()).isEqualTo(BLOB);
        assertThat(body.pin()).isEqualTo(Option.some("cloudbb-11"));
        assertThat(body.spec().sha()).isEqualTo(HEAD);
        assertThat(body.spec().repo()).isEqualTo("pragmaticalabs/temper");
        assertThat(body.spec().kind()).isEqualTo("build");
        assertThat(body.spec().args()).containsExactly("test", "-pl", "v2", "-am");
        assertThat(body.spec().tests()).containsExactly("FooTest#bar", "BazTest");
        assertThat(body.spec().memGiB()).isEqualTo(Option.some(8));
        assertThat(body.spec().net()).isEqualTo("isolated");
        assertThat(body.spec().runDeadlineSeconds()).isEqualTo(Option.some(900));
    }

    @Test
    void exec_submitsAnExecSpecWithTheArgvAfterTheDoubleDash_andTheBaseNamed() {
        var answer = run("exec", "--src", "work", "--base", "origin/release-0.1", "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4",
                         "--exclusive", "--", "python3", "model.py");

        assertThat(answer.code()).as(answer.err()).isZero();
        assertThat(bundled).containsExactly("work|origin/release-0.1");
        assertThat(submittedBody().spec().kind()).isEqualTo("exec");
        assertThat(submittedBody().spec().args()).containsExactly("python3", "model.py");
        assertThat(submittedBody().spec().exclusive()).isTrue();
        assertThat(submittedBody().spec().net()).isEqualTo("host");
    }

    /// #455 NIT: the check that the submitted sha holds the definitions file (#451) belongs to `mutate` alone; the other kinds name no file, so they never ask the repository.
    @Test
    void buildAndExec_neverAskTheRepositoryWhetherTheShaHoldsAFile() {
        assertThat(run("build", "--src", "work", "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--full-reason", "CI cannot run it", "--", "verify").code()).isZero();
        assertThat(run("exec", "--src", "work", "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--", "true").code()).isZero();
        assertThat(calls).containsExactly("upload 3", "submit", "upload 3", "submit");
        assertThat(held).isEmpty();
    }

    @Test
    void aDedupAnswer_isPrintedAsTheControllerWroteIt() {
        submitAnswer = Result.success("{\"id\":\"t-3\",\"dedup\":true,\"text\":\"dedup-of t-3\"}");

        assertThat(run("build", "--src", "work", "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--full-reason", "CI cannot run it", "--", "verify").out()).isEqualTo("dedup-of t-3\nfull-reason: CI cannot run it\n");
    }

    @Test
    void anAnswerWithAUsualRun_saysBothNumbersOnStderr_andTheSubmitSucceeds() {
        submitAnswer = Result.success(answerWithUsualRun(4_260, false));

        var answer = run("exec", "--src", "work", "--repo", "o/r", "--lane", "lane-a", "--deadline", "90", "--", "true");

        assertThat(answer.code()).as(answer.err()).isZero();
        assertThat(answer.out()).isEqualTo("ticket t-9\n");
        assertThat(answer.err()).isEqualTo("run time: the last runs of this shape took 71 min (median); --deadline is 90 min\n");
    }

    @Test
    void aUsualRunThatEndedAtItsLimit_isSaidAsAtLeast() {
        submitAnswer = Result.success(answerWithUsualRun(5_400, true));

        assertThat(run("exec", "--src", "work", "--repo", "o/r", "--lane", "lane-a", "--deadline", "90", "--", "true").err())
            .isEqualTo("run time: the last runs of this shape took at least 90 min (median); --deadline is 90 min\n");
    }

    /// A controller that does not send the field: nothing is said, and the answer still reads.
    @Test
    void anAnswerWithoutAUsualRun_saysNothing() {
        var answer = run("exec", "--src", "work", "--repo", "o/r", "--lane", "lane-a", "--deadline", "90", "--", "true");

        assertThat(answer.code()).as(answer.err()).isZero();
        assertThat(answer.err()).isEmpty();
    }

    /// A CLI from before the field reads the answer into these three parts.
    @Test
    void aCliWithoutTheField_readsAnAnswerThatCarriesIt() {
        var read = ProtocolJson.mapper().readString(answerWithUsualRun(4_260, false), EarlierAnswer.class);

        assertThat(read.unwrap()).isEqualTo(new EarlierAnswer("t-9", false, "ticket t-9"));
    }

    record EarlierAnswer(String id, boolean dedup, String text) {}

    private static String answerWithUsualRun(long median, boolean atLeast) {
        return "{\"id\":\"t-9\",\"dedup\":false,\"text\":\"ticket t-9\",\"usual_run\":{\"median_seconds\":" + median
               + ",\"deadline_seconds\":5400,\"at_least\":" + atLeast + "}}";
    }

    @Test
    void aBundleOf64MiBPlusOne_isRefusedBeforeAnyUpload_andOf64MiBIsAccepted() {
        bundle = Result.success(Sources.Bundle.bundle(HEAD, new byte[CAP + 1]));

        var refused = run("build", "--src", "work", "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--full-reason", "CI cannot run it", "--", "verify");

        assertThat(refused.code()).isEqualTo(30);
        assertThat(refused.err()).contains("64 MiB");
        assertThat(calls).as("nothing is uploaded or submitted").isEmpty();

        bundle = Result.success(Sources.Bundle.bundle(HEAD, new byte[CAP]));

        assertThat(run("build", "--src", "work", "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--full-reason", "CI cannot run it", "--", "verify").code()).isZero();
        assertThat(calls).containsExactly("upload " + CAP, "submit");
    }

    @Test
    void aMissingDeadline_isUsageNamingTheFlag_andAsksNothing() {
        assertThat(run("build", "--src", "work", "--repo", "o/r", "--lane", "lane-a", "--", "verify").code()).isEqualTo(30);
        assertThat(run("build", "--src", "work", "--repo", "o/r", "--lane", "lane-a", "--mem", "4", "--full-reason", "CI cannot run it", "--", "verify").err()).contains("--deadline");
        assertThat(run("exec", "--src", "work", "--repo", "o/r", "--lane", "lane-a", "--", "true").err()).contains("--deadline");
        assertThat(calls).isEmpty();
    }

    @Test
    void aDeadlineOverTheMaximum_isUsageNamingTheMaximum_andAsksNothing() {
        var over = run("build", "--src", "work", "--repo", "o/r", "--lane", "lane-a", "--deadline", "2400", "--mem", "4", "--full-reason", "CI cannot run it", "--", "verify");

        assertThat(over.code()).isEqualTo(30);
        assertThat(over.err()).contains("--deadline").contains("1440");
        assertThat(run("build", "--src", "work", "--repo", "o/r", "--lane", "lane-a", "--deadline", "1441", "--mem", "4", "--full-reason", "CI cannot run it", "--", "verify").code()).isEqualTo(30);
        assertThat(calls).isEmpty();
    }

    @Test
    void aDeadlineAtTheMaximum_isAccepted() {
        assertThat(run("build", "--src", "work", "--repo", "o/r", "--lane", "lane-a", "--deadline", "1440", "--mem", "4", "--full-reason", "CI cannot run it", "--", "verify").code()).isZero();
    }

    @Test
    void aMissingSourceRepoOrLane_isUsageNamingIt_andAsksNothing() {
        assertThat(run("build", "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--full-reason", "CI cannot run it", "--", "verify").err()).contains("--src");
        assertThat(run("build", "--src", "work", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--full-reason", "CI cannot run it", "--", "verify").err()).contains("--repo");
        assertThat(run("build", "--src", "work", "--repo", "o/r", "--deadline", "30", "--mem", "4", "--full-reason", "CI cannot run it", "--", "verify").err()).contains("--lane");
        assertThat(run("exec", "--src", "work", "--repo", "o/r", "--lane", "lane-a", "--deadline", "30").err()).contains("argv");
        assertThat(calls).isEmpty();
        assertThat(bundled).isEmpty();
    }

    @Test
    void aShaSource_isUsageNamingWhy_andAFlagTheVerbDoesNotNameIsUsage() {
        var sha = run("build", "--sha", HEAD, "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--full-reason", "CI cannot run it", "--", "verify");

        assertThat(sha.code()).isEqualTo(30);
        assertThat(sha.err()).contains("--sha");
        var noGate = run("build", "--src", "work", "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--no-gate", "--full-reason", "CI cannot run it", "--", "verify");

        assertThat(noGate.code()).isEqualTo(30);
        assertThat(noGate.err()).as("a job has no gate (CTO 2026-12-12): the flag is unknown like any other").contains("unknown flag --no-gate");
        assertThat(calls).isEmpty();
    }

    @Test
    void gitFailing_refusesWithItsText_andUploadsNothing() {
        bundle = Refusal.usage("git: bad revision origin/main").result();

        var answer = run("build", "--src", "work", "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--full-reason", "CI cannot run it", "--", "verify");

        assertThat(answer.code()).isEqualTo(30);
        assertThat(answer.err()).contains("bad revision");
        assertThat(calls).isEmpty();
    }

    @Test
    void aFailedUpload_submitsNothing_andAFailedSubmitEndsOnItsCode() {
        uploadAnswer = Refusal.auth("the controller refused the key").result();

        assertThat(run("build", "--src", "work", "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--full-reason", "CI cannot run it", "--", "verify").code()).isEqualTo(31);
        assertThat(calls).containsExactly("upload 3");

        calls.clear();
        uploadAnswer = Result.success(BLOB);
        submitAnswer = Refusal.usage("the controller refused the submit (422)").result();

        var refused = run("build", "--src", "work", "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--full-reason", "CI cannot run it", "--", "verify");

        assertThat(refused.code()).isEqualTo(30);
        assertThat(refused.err()).contains("422");
    }

    @Test
    void anAnswerThatIsNotTheSubmitAnswer_isProtocol32() {
        submitAnswer = Result.success("not json");

        assertThat(run("build", "--src", "work", "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--full-reason", "CI cannot run it", "--", "verify").code()).isEqualTo(32);
    }

    @Test
    void aWorkingDirectoryWithAnUncommittedEdit_isRefusedWith30_andNothingIsUploadedOrSubmitted() throws Exception {
        var work = Files.createDirectories(directory.resolve("work"));

        git(work, "init", "-q", "-b", "main");
        Files.writeString(work.resolve("a.txt"), "one\n");
        git(work, "add", "-A");
        git(work, "-c", "user.name=t", "-c", "user.email=t@example.invalid", "-c", "commit.gpgsign=false", "commit", "-q", "-m", "base");
        Files.writeString(work.resolve("a.txt"), "two\n");
        git(work, "-c", "user.name=t", "-c", "user.email=t@example.invalid", "-c", "commit.gpgsign=false", "commit", "-q", "-am", "second");
        Files.writeString(work.resolve("a.txt"), "three, not committed\n");
        realSources = GitSources.GIT;

        var refused = run("build", "--src", work.toString(), "--base", "HEAD~1", "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--full-reason", "CI cannot run it", "--", "verify");

        assertThat(refused.code()).isEqualTo(30);
        assertThat(refused.err()).contains("1 changed path");
        assertThat(calls).as("nothing is uploaded or submitted").isEmpty();
    }

    @Test
    void aBaseNoRemoteTrackingRefHolds_isRefusedWith30NamingTheCommit_andNothingIsUploadedOrSubmitted() throws Exception {
        var work = Files.createDirectories(directory.resolve("work"));

        git(work, "init", "-q", "-b", "main");
        Files.writeString(work.resolve("a.txt"), "one\n");
        git(work, "add", "-A");
        git(work, "-c", "user.name=t", "-c", "user.email=t@example.invalid", "-c", "commit.gpgsign=false", "commit", "-q", "-m", "base");
        Files.writeString(work.resolve("a.txt"), "two\n");
        git(work, "-c", "user.name=t", "-c", "user.email=t@example.invalid", "-c", "commit.gpgsign=false", "commit", "-q", "-am", "local only");
        Files.writeString(work.resolve("a.txt"), "three\n");
        git(work, "-c", "user.name=t", "-c", "user.email=t@example.invalid", "-c", "commit.gpgsign=false", "commit", "-q", "-am", "third");
        git(work, "remote", "add", "origin", "https://github.com/o/r.git");
        git(work, "update-ref", "refs/remotes/origin/main", "HEAD~2");
        realSources = GitSources.GIT;

        var refused = run("build", "--src", work.toString(), "--base", "HEAD~1", "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--full-reason", "CI cannot run it", "--", "verify");

        assertThat(refused.code()).isEqualTo(30);
        assertThat(refused.err()).contains("no remote-tracking branch");
        assertThat(calls).as("nothing is uploaded or submitted").isEmpty();
    }

    @Test
    void aCloneWhoseRemoteNamesAnotherRepoThanRepo_isRefusedWith30NamingRepo_andNothingIsUploadedOrSubmitted() throws Exception {
        var work = Files.createDirectories(directory.resolve("work"));

        git(work, "init", "-q", "-b", "main");
        Files.writeString(work.resolve("a.txt"), "one\n");
        git(work, "add", "-A");
        git(work, "-c", "user.name=t", "-c", "user.email=t@example.invalid", "-c", "commit.gpgsign=false", "commit", "-q", "-m", "base");
        Files.writeString(work.resolve("a.txt"), "two\n");
        git(work, "-c", "user.name=t", "-c", "user.email=t@example.invalid", "-c", "commit.gpgsign=false", "commit", "-q", "-am", "second");
        git(work, "remote", "add", "fork", "https://github.com/someone/r.git");
        git(work, "update-ref", "refs/remotes/fork/main", "HEAD");
        realSources = GitSources.GIT;

        var refused = run("build", "--src", work.toString(), "--base", "HEAD~1", "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--full-reason", "CI cannot run it", "--", "verify");

        assertThat(refused.code()).isEqualTo(30);
        assertThat(refused.err()).contains("--repo o/r").contains("fork=https://github.com/someone/r.git");
        assertThat(calls).as("nothing is uploaded or submitted").isEmpty();
    }

    @Test
    void theSubmitBody_carriesNoAgentVersion_theControllerStampsTheFleetsOwn() {
        assertThat(run("build", "--src", "work", "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--full-reason", "CI cannot run it", "--", "verify").code()).isZero();
        assertThat(submitted).hasSize(1);
        assertThat(submitted.getFirst()).doesNotContain("agent_version").doesNotContain("agentVersion");
    }

    private static void git(Path in, String... args) throws Exception {
        var command = new ArrayList<String>(List.of("git", "-C", in.toString(),
                                                                // #288: no background git (maintenance, gc --auto) in a fixture repo
                                                                "-c", "gc.auto=0", "-c", "maintenance.auto=false", "-c", "gc.autoDetach=false"));

        command.addAll(List.of(args));

        var builder = new ProcessBuilder(command).redirectErrorStream(true);

        builder.environment().keySet().removeIf(name -> name.startsWith("GIT_"));

        var process = builder.start();
        var output = new String(process.getInputStream().readAllBytes());

        assertThat(process.waitFor()).as(String.join(" ", command) + ": " + output).isZero();
    }

    private SubmitBody submittedBody() {
        assertThat(submitted).hasSize(1);

        return ProtocolJson.mapper().readString(submitted.getFirst(), SubmitBody.class).unwrap();
    }

    private static final String[] BASE = {"--src", "work", "--repo", "o/r", "--lane", "lane-a", "--deadline", "30"};

    private Cli.Answer submit(String kind, List<String> flags, List<String> command) {
        var args = new ArrayList<String>(List.of(kind));

        args.addAll(List.of(BASE));
        args.addAll(flags);
        args.add("--");
        args.addAll(command);
        return Cli.run(args, Result.success(env()));
    }

    /// Breaking input: a build whose size nobody knows from its flags. It must still say its memory: a whole module, an IT run, a blank test list.
    @Test
    void aBuildWithoutMem_thatIsNotNamedTestsOnly_isUsageNamingTheFlag_andAsksNothing() {
        for (var flags : List.of(List.<String> of(), List.of("--its", "FooIT"), List.of("--tests", "FooTest", "--its", "FooIT"), List.of("--tests", ","))) {
            var refused = submit("build", flags, List.of("-pl", "x", "-am", "test"));

            assertThat(refused.code()).as("%s", flags).isEqualTo(30);
            assertThat(refused.err()).as("%s", flags).contains("build needs --mem <GiB>").contains("C-BUILDS-1221");
        }

        assertThat(calls).isEmpty();
    }

    @Test
    void namedTestsWithoutMem_askFourGiB_andAGivenMemStays() {
        assertThat(submit("build", List.of("--tests", "FooTest"), List.of("-pl", "x", "-am", "test")).code()).isZero();
        assertThat(submittedBody().spec().memGiB()).isEqualTo(Option.some(4));

        submitted.clear();
        assertThat(submit("build", List.of("--tests", "FooTest", "--mem", "6", "--mem-reason", "r"), List.of("-pl", "x", "-am", "test")).code()).isZero();
        assertThat(submittedBody().spec().memGiB()).isEqualTo(Option.some(6));
    }

    /// #602: what runs more than the named tests must say its memory: a goal past `test`, or a name that starts with a wildcard.
    @Test
    void namedTestsThatAreMoreThanAPart_mustSayTheirMemory() {
        for (var command : List.of(List.of("-pl", "x", "-am", "verify"), List.of("-pl", "x", "-am", "verify", "-DskipITs"), List.of("-pl", "x", "-am", "test", "package"),
                                   List.of("-pl", "x", "-am", "surefire:test"), List.of("-pl", "x", "-am", "test-compile"), List.of("-pl", "x", "-am", "clean"))) {
            var refused = submit("build", List.of("--tests", "FooTest"), command);

            assertThat(refused.code()).as("%s", command).isEqualTo(30);
            assertThat(refused.err()).as("%s", command).contains("build needs --mem <GiB>");
        }
        for (var names : List.of("*", "**", "*#*", "*Test", ".*", "FooTest,*")) {
            var refused = submit("build", List.of("--tests", names), List.of("-pl", "x", "-am", "test"));

            assertThat(refused.code()).as(names).isEqualTo(30);
            assertThat(refused.err()).as(names).contains("build needs --mem <GiB>");
        }

        assertThat(calls).isEmpty();
    }

    @Test
    void namesWithAWildcardInside_andACleanFirst_stillAskFourGiB() {
        assertThat(submit("build", List.of("--tests", "Foo*Test,org.foo.BarTest#runs"), List.of("-pl", "x", "-am", "clean", "test")).code()).isZero();
        assertThat(submittedBody().spec().memGiB()).isEqualTo(Option.some(4));
    }

    @Test
    void buildWithMem_isAccepted_andExecWithoutMem_isAccepted() {
        assertThat(submit("build", List.of("--mem", "4"), List.of("-pl", "x", "-am", "test")).code()).isZero();
        assertThat(submit("exec", List.of(), List.of("true")).code()).isZero();
    }

    @Test
    void aWholeReactorVerifyWithoutAReason_isUsage_andAsksNothing() {
        var refused = submit("build", List.of("--mem", "16"), List.of("verify"));

        assertThat(refused.code()).isEqualTo(30);
        assertThat(refused.err()).contains("a host full run needs --full-reason \"<what CI cannot run>\"").contains("C-BUILDS-1221 T4");
        assertThat(calls).isEmpty();
    }

    @Test
    void aWholeReactorVerifyWithAReason_isAccepted_printsTheReason_andSendsItNowhere() {
        var answer = submit("build", List.of("--mem", "16", "--full-reason", "  needs the cloud ITs  "), List.of("verify"));

        assertThat(answer.code()).as(answer.err()).isZero();
        assertThat(answer.out()).isEqualTo("ticket t-9\nfull-reason: needs the cloud ITs\n");
        assertThat(submitted).hasSize(1);
        assertThat(submitted.getFirst()).doesNotContain("needs the cloud ITs").doesNotContain("full");
    }

    /// C-506-R (v506a NIT): a reason holding line breaks prints as ONE line, so it cannot add lines to the transcript.
    @Test
    void aReasonWithLineBreaks_printsAsOneLine() {
        var answer = submit("build", List.of("--mem", "16", "--full-reason", "needs\nthe cloud\r\n  ITs"), List.of("verify"));

        assertThat(answer.code()).as(answer.err()).isZero();
        assertThat(answer.out()).isEqualTo("ticket t-9\nfull-reason: needs the cloud ITs\n");
    }

    @Test
    void buildsThatAreNotFullRuns_needNoReason() {
        assertThat(submit("build", List.of("--mem", "4"), List.of("-pl", "x", "-am", "verify")).code()).isZero();
        assertThat(submit("build", List.of("--mem", "4", "--tests", "FooTest"), List.of("test")).code()).isZero();
        assertThat(submit("build", List.of("--mem", "4", "--its", "FooIT"), List.of("verify")).code()).isZero();
        assertThat(submit("build", List.of("--mem", "4", "--bootstrap", "jbct/jbct-maven-plugin"), List.of("verify")).code()).isZero();
        assertThat(submit("build", List.of("--mem", "4"), List.of("compile")).code()).isZero();
        assertThat(submit("build", List.of("--mem", "4"), List.of("-f", "sub/pom.xml", "verify")).code()).as("-f <sub-pom> selects (C-506-R F3)").isZero();
        assertThat(submit("build", List.of("--mem", "4"), List.of("--file=sub", "verify")).code()).as("--file=<sub dir> selects").isZero();
    }

    /// C-506-R F3: `-f` naming the root pom is still the whole reactor.
    @Test
    void aRootPomFile_staysAWholeReactorBuild() {
        for (var file : List.of("pom.xml", "./pom.xml", ".")) {
            var refused = submit("build", List.of("--mem", "4"), List.of("-f", file, "verify"));

            assertThat(refused.code()).as(file).isEqualTo(30);
            assertThat(refused.err()).as(file).contains("needs --full-reason");
        }
        assertThat(calls).isEmpty();
    }

    /// C-506-R R1 (CTO 2026-12-21): --bootstrap is exempt from --full-reason only, never from --mem: a bootstrap is a real Maven run.
    @Test
    void aBootstrapBuildWithoutMem_isUsage() {
        var refused = submit("build", List.of("--bootstrap", "jbct/jbct-maven-plugin"), List.of("verify"));
        var withTests = submit("build", List.of("--bootstrap", "jbct/jbct-maven-plugin", "--tests", "FooTest"), List.of("test"));

        assertThat(refused.code()).isEqualTo(30);
        assertThat(refused.err()).contains("build needs --mem <GiB>");
        assertThat(withTests.code()).isEqualTo(30);
        assertThat(calls).isEmpty();
    }

    @Test
    void aReasonOnABuildThatIsNotAFullRun_isUsage() {
        var selected = submit("build", List.of("--mem", "4", "--full-reason", "x"), List.of("-pl", "x", "-am", "verify"));
        var compile = submit("build", List.of("--mem", "4", "--full-reason", "x"), List.of("compile"));
        var filtered = submit("build", List.of("--mem", "4", "--full-reason", "x", "--tests", "FooTest"), List.of("test"));

        assertThat(List.of(selected.code(), compile.code(), filtered.code())).containsOnly(30);
        assertThat(selected.err()).contains("--full-reason is for a whole-reactor build only").doesNotContain("runs tests");
        assertThat(submit("exec", List.of("--full-reason", "x"), List.of("true")).err()).contains("unknown flag --full-reason");
        assertThat(calls).isEmpty();
    }

    @Test
    void anEmptyOrOverlongReason_isUsage() {
        var empty = submit("build", List.of("--mem", "4", "--full-reason", "   "), List.of("verify"));
        var over = submit("build", List.of("--mem", "4", "--full-reason", "x".repeat(201)), List.of("verify"));

        assertThat(List.of(empty.code(), over.code())).containsOnly(30);
        assertThat(over.err()).contains("--full-reason must be 1 to 200 characters");
        assertThat(calls).isEmpty();
        assertThat(submit("build", List.of("--mem", "4", "--full-reason", "x".repeat(200)), List.of("verify")).code()).isZero();
    }

    /// #623: each small shape that asks above 4 GiB without a reason is booked at 4, and one line says so.
    @Test
    void aSmallBuildAskingMoreThanFourGiB_isBookedAtFour_andSaysSo() {
        var small = List.of(List.of("--mem", "8"), List.of("--mem", "6", "--tests", "A,B#x,B#y,C"));
        var commands = List.of(List.of("-pl", "v2/temper-cli", "-am", "clean", "test-compile"),
                               List.of("-pl", "aether/node", "-am", "test"));

        for (var index = 0; index < small.size(); index++) {
            submitted.clear();

            var answer = submit("build", small.get(index), commands.get(index));

            assertThat(answer.code()).as(answer.err()).isZero();
            assertThat(answer.out()).isEqualTo("ticket t-9\n");
            assertThat(answer.err()).startsWith("booked at 4 GiB, not " + small.get(index).get(1) + ": ").endsWith("\n").containsOnlyOnce("\n");
            assertThat(submittedBody().spec().memGiB()).isEqualTo(Option.some(4));
        }
    }

    @Test
    void anythingElse_orAReason_isBookedAsAsked() {
        var compile = List.of("-pl", "x", "-am", "test-compile");
        var test = List.of("-pl", "x", "-am", "test");

        kept(List.of("--mem", "8", "--mem-reason", "killed at 4"), compile);
        kept(List.of("--mem", "8", "--tests", "A", "--mem-reason", "killed at 4"), test);
        kept(List.of("--mem", "6"), List.of("test-compile"));
        kept(List.of("--mem", "6"), List.of("-pl", "!aether/ember", "-am", "test-compile"));
        kept(List.of("--mem", "6", "--tests", "A"), List.of("-pl", "aether/ember", "-am", "test"));
        kept(List.of("--mem", "6", "--tests", "A"), List.of("-pl", "x,:ember", "-am", "test"));
        kept(List.of("--mem", "6", "--tests", "A,B,C,D"), test);
        kept(List.of("--mem", "6", "--tests", "*Test"), test);
        kept(List.of("--mem", "6", "--tests", "Foo*"), test);
        kept(List.of("--mem", "6", "--tests", "A", "--its", "BIT"), List.of("-pl", "x", "-am", "verify"));
        kept(List.of("--mem", "6"), test);
        kept(List.of("--mem", "6"), List.of("-pl", "x", "-am", "-amd", "test-compile"));
        kept(List.of("--mem", "6", "--bootstrap", "x"), compile);
        kept(List.of("--mem", "4", "--tests", "A"), test);
        kept(List.of("--mem", "2"), compile);
    }

    private void kept(List<String> flags, List<String> command) {
        submitted.clear();

        var answer = submit("build", flags, command);

        assertThat(answer.code()).as(flags + " " + command + " " + answer.err()).isZero();
        assertThat(answer.err()).as(flags + " " + command).isEmpty();
        assertThat(submittedBody().spec().memGiB()).as(flags + " " + command)
                                                   .isEqualTo(Option.some(Integer.parseInt(flags.get(1))));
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
                               calls.add("upload " + content.length);

                               return uploadAnswer;
                           }

                           @Override
                           public Result<String> submit(String body) {
                               calls.add("submit");
                               submitted.add(body);

                               return submitAnswer;
                           }
                       },
                       new Reads() {
                           @Override
                           public Result<TicketReading> ticket(String ticketId) {
                               assertThat(readings).as("a submit without --wait never polls").isNotEmpty();
                               calls.add("read " + ticketId + "@" + Duration.between(T0, now).toSeconds());

                               return Result.success(TicketReading.ticketReading(readings.size() == 1 ? readings.getFirst() : readings.removeFirst(),
                                                                                 Option.none(),
                                                                                 Option.none()));
                           }

                           @Override
                           public Result<List<String>> alarms() {
                               return Result.success(List.of());
                           }
                       },
                       () -> now,
                       pause -> {
                           now = now.plus(pause);

                           return Unit.unit();
                       },
                       () -> Option.some(Parent.parent(4242, T0)),
                       (_, _) -> Result.success(Unit.unit()),
                       new Sources() {
                           @Override
                           public Result<Unit> holds(String directory, String sha, String path) {
                               held.add(directory + "|" + sha + "|" + path);

                               return Result.success(Unit.unit());
                           }

                           @Override
                           public Result<Sources.Bundle> bundle(String src, String base) {
                               throw new AssertionError("a submit bundles for its --repo");
                           }

                           @Override
                           public Result<Sources.Bundle> bundle(String src, String base, String repo) {
                               bundled.add(src + "|" + base);

                               return realSources == null ? bundle : realSources.bundle(src, base, repo);
                           }
                       },
                       ProtocolSubmitCodec.PROTOCOL).withProgress(line -> {
                           calls.add("said " + line);

                           return Unit.unit();
                       });
    }
}
