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

import org.pragmatica.temper.v2.protocol.record.LostReason;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import tools.jackson.databind.JsonNode;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// The sending form of `temper prove` (temper#553, slice 5) on an invented git repository, a controller in memory and a sleeper
/// that moves a clock: what is sent, when, and when the command ends.
class ProveSendTest {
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
    private final List<JsonNode> submits = new ArrayList<>();
    private final List<String> said = new ArrayList<>();
    private final List<Run> runs = new ArrayList<>();
    private Instant now = Instant.parse("2026-12-23T00:00:00Z");
    private int reads;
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
    void anEmptyGroup_sendsEveryJobOnce_withTheParent_andPasses() {
        var answer = send();

        assertThat(answer.code()).as(answer.out() + answer.err()).isZero();
        assertThat(answer.out()).endsWith("PASSED " + proving.commit() + "\n").contains(", parent L1");
        assertThat(submits).hasSize(jobs.size());
        assertThat(submits).allSatisfy(body -> {
            assertThat(body.path("parent").asString()).isEqualTo("L1");
            assertThat(body.path("lane").asString()).isEqualTo("prove-" + proving.commit());
            assertThat(body.path("spec").path("fresh").asBoolean()).isTrue();
        });
        assertThat(sleeps).startsWith(Duration.ofSeconds(10));
    }

    @Test
    void aVerdictHeldOpenByARun_doesNotEndTheLoop() {
        passedAllBut(-1);
        var held = add(0, "RUNNING");

        held.spec = spec(jobs.getFirst(), proving.commit(), List.of("-DskipTests"));
        held.finishesAt = 4;
        var answer = send();

        assertThat(answer.code()).as(answer.out() + answer.err()).isZero();
        assertThat(reads).isGreaterThanOrEqualTo(4);
        assertThat(sleeps).contains(Duration.ofSeconds(60));
        assertThat(submits).isEmpty();
    }

    @Test
    void sendingWithoutALane_isRefused_withNothingSent() {
        var answer = run(env(), "--base", "main");

        assertThat(answer.code()).isEqualTo(2);
        assertThat(answer.err()).contains("--lane");
        assertThat(submits).isEmpty();
        assertThat(reads).isZero();
    }

    @Test
    void aLaneOrAWait_withCheck_isRefused() {
        assertThat(run(env(), "--check", "--base", "main", "--lane", "L1").code()).isEqualTo(2);
        assertThat(run(env(), "--plan", "--base", "main", "--wait", "5").code()).isEqualTo(2);
        assertThat(run(env(), "--lane", "L1", "--base", "main", "--wait", "0").code()).isEqualTo(2);
        assertThat(reads).isZero();
    }

    @Test
    void aReplacementSpendsTheRepeat() {
        passedAllBut(0);
        add(0, "LOST").original = "t-orphaned";
        var answer = send();

        assertThat(answer.code()).as(answer.out() + answer.err()).isEqualTo(20);
        assertThat(submits).isEmpty();
    }

    @Test
    void undecidedOnOneRead_isNoEnding() {
        passedAllBut(0);
        add(0, "LOST").original = "t-orphaned";
        add(0, "PASSED").hiddenAt = 1;
        var answer = send();

        assertThat(answer.code()).as(answer.out() + answer.err()).isZero();
        assertThat(reads).isEqualTo(2);
        assertThat(submits).isEmpty();
    }

    @Test
    void aRepeatRisesOneMemoryStep_andThereIsNoThird() {
        passedAllBut(0);
        outcome = (job, attempt) -> "OOM_OWN";
        var answer = send();
        var first = jobs.getFirst().job().memoryGiB();

        assertThat(answer.code()).as(answer.out() + answer.err()).isEqualTo(20);
        assertThat(submits).extracting(body -> body.path("spec").path("mem_gi_b").asInt())
                           .hasSize(2)
                           .startsWith(first)
                           .allMatch(memory -> memory >= first);
        assertThat(submits.getLast().path("spec").path("mem_gi_b").asInt()).isGreaterThan(first);
    }

    @Test
    void aRunMissingFromOneRead_isNotSentAgain() {
        passedAllBut(-1);
        runs.getFirst().hiddenAt = 1;
        var answer = send();

        assertThat(answer.code()).as(answer.out() + answer.err()).isZero();
        assertThat(submits).isEmpty();
    }

    @Test
    void aLostAnswer_sendsNoSecondJob() {
        passedAllBut(0);
        lostAnswers = 1;
        var answer = send();

        assertThat(answer.code()).as(answer.out() + answer.err()).isZero();
        assertThat(submits).hasSize(1);
    }

    @Test
    void aSentRunThatNoJobMatches_stopsTheCommand() {
        stored = run -> run.spec = spec(jobs.get(run.job), proving.commit(), List.of("-DskipTests"));
        var answer = send();

        assertThat(answer.code()).isEqualTo(20);
        assertThat(answer.err()).contains("does not match");
        assertThat(submits).hasSize(1);
    }

    @Test
    void aControllerThatDropsTheParent_gotOneJobAtMost() {
        stored = run -> run.parent = null;
        var answer = send();

        assertThat(answer.code()).isEqualTo(20);
        assertThat(answer.err()).contains("does not carry the parent lane L1");
        assertThat(answer.out()).isEqualTo("UNDECIDED " + proving.commit() + "\n");
        assertThat(submits).hasSize(1);
    }

    @Test
    void afterAFailure_nothingIsSent_andTheRunningJobIsFollowed() {
        passedAllBut(0, 1, 2);
        add(0, "FAILED");
        add(1, "LOST");
        add(2, "RUNNING").finishesAt = 3;
        var answer = send();

        assertThat(answer.code()).as(answer.out() + answer.err()).isEqualTo(10);
        assertThat(submits).isEmpty();
        assertThat(reads).isEqualTo(3);
        assertThat(said).singleElement().asString().startsWith("FAILED");
    }

    @Test
    void aFailureThatALaterReadNoLongerShows_staysFailed() {
        passedAllBut(0, 1);
        var red = add(0, "FAILED");
        add(1, "RUNNING").finishesAt = 3;
        red.hiddenFrom = 2;
        var answer = send();

        assertThat(answer.code()).as(answer.out() + answer.err()).isEqualTo(10);
        assertThat(submits).isEmpty();
    }

    @Test
    void anUnreadableRun_isNoReasonToSend() {
        passedAllBut(0);
        add(0, "UNREADABLE");
        var answer = send();

        assertThat(answer.code()).as(answer.out() + answer.err()).isEqualTo(20);
        assertThat(submits).isEmpty();
    }

    @Test
    void aRestartedCommand_continuesAfterItsFirstSend() {
        killAtSubmit = 2;
        assertThatThrownBy(this::send).isInstanceOf(Killed.class);
        killAtSubmit = 0;
        var answer = send();

        assertThat(answer.code()).as(answer.out() + answer.err()).isZero();
        assertThat(runs).hasSize(jobs.size());
    }

    @Test
    void aRestartedCommand_continuesAfterItsRepeat() {
        passedAllBut(0);
        add(0, "LOST");
        outcome = (job, attempt) -> "RUNNING";
        killAtSleep = Duration.ofSeconds(60);
        assertThatThrownBy(this::send).isInstanceOf(Killed.class);
        killAtSleep = null;
        runs.getLast().finishesAt = reads + 2;
        var answer = send();

        assertThat(answer.code()).as(answer.out() + answer.err()).isZero();
        assertThat(submits).hasSize(1);
    }

    @Test
    void theWaitEnds_undecided_namingWhatRuns() {
        passedAllBut(0);
        var running = add(0, "RUNNING");
        var answer = run(env(), "--lane", "L1", "--base", "main", "--wait", "5");

        assertThat(answer.code()).as(answer.out() + answer.err()).isEqualTo(20);
        assertThat(answer.err()).contains("still running: " + running.id).contains("go on").contains("not cancelled");
        assertThat(answer.out()).endsWith("UNDECIDED " + proving.commit() + "\n");
        assertThat(sleeps).hasSize(5);
    }

    @Test
    void anUnreachableController_isTriedUntilTheWaitEnds_andSaidOnce() {
        unreachable = true;
        var answer = run(env(), "--lane", "L1", "--base", "main", "--wait", "5");

        assertThat(answer.code()).as(answer.out() + answer.err()).isEqualTo(20);
        assertThat(said).hasSize(1);
        assertThat(sleeps).hasSize(5);
        assertThat(submits).isEmpty();
    }

    @Test
    void anotherHead_orATreeWithChanges_sendsNothing() {
        bundle = Result.success(Sources.Bundle.bundle("0".repeat(40), new byte[]{1}));
        assertThat(send()).satisfies(answer -> assertThat(answer.err()).contains("--head is not it"))
                          .extracting(Cli.Answer::code)
                          .isEqualTo(2);
        bundle = Refusal.usage("1 changed path in the working tree").result();
        assertThat(send()).satisfies(answer -> assertThat(answer.err()).contains("changed path"))
                          .extracting(Cli.Answer::code)
                          .isEqualTo(2);
        assertThat(submits).isEmpty();
        assertThat(reads).isZero();
    }

    @Test
    void aBaseThatMovedUnderABuiltModule_isRefusedOnlyWhileTheGroupIsEmpty() throws IOException, InterruptedException {
        moveTheBase();

        var refused = send();

        assertThat(refused.code()).isEqualTo(2);
        assertThat(refused.err()).contains("the base moved");
        assertThat(submits).isEmpty();

        passedAllBut(0);
        assertThat(send().code()).isZero();
        assertThat(submits).hasSize(1);
    }

    @Test
    void aCompileErrorInTheInstallStep_isSaidFirst_andStaysUndecided() {
        passedAllBut(0);
        add(0, "BOOTSTRAP");
        var answer = send();

        assertThat(answer.code()).as(answer.out() + answer.err()).isEqualTo(20);
        assertThat(answer.out()).startsWith("does not compile: /w/lib/src/main/java/L.java:3 cannot find symbol\n");
        assertThat(run(env(), "--check", "--base", "main").out()).startsWith("does not compile: ");
    }

    /// The row is what `temper show q3lfnomvskz9` printed on 2026-12-23, but for the id and the lane.
    @Test
    void aRefusedSubmit_exitsTwoWithTheReason_andTheNextCallSendsAgain() {
        refuses = 1;
        var refused = send();

        assertThat(refused.code()).as(refused.out() + refused.err()).isEqualTo(2);
        assertThat(refused.err()).contains("(422)").contains("budget exceeds every host");
        assertThat(submits).isEmpty();
        assertThat(run(env(), "--check", "--base", "main").out()).contains(refusedRows.getFirst() + ": not counted; the controller refused it, it never ran")
                                                              .contains("NOT SENT")
                                                              .endsWith("UNDECIDED " + proving.commit() + "\n");

        var answer = send();

        assertThat(answer.code()).as(answer.out() + answer.err()).isZero();
        assertThat(submits).hasSize(jobs.size());
    }

    @Test
    void aRefusedRepeat_exitsTwo_andTheNextCallRepeats() {
        passedAllBut(0);
        add(0, "LOST");
        refuses = 1;

        assertThat(send().code()).isEqualTo(2);
        assertThat(send().code()).isZero();
        assertThat(submits).hasSize(1);
    }

    @Test
    void whateverStopsTheSending_exitsTwo() {
        for (var cause : List.of(ReadFailure.Auth.auth(401, "the key is refused"),
                                 ReadFailure.Protocol.protocol("status 302", "a status this CLI does not read"),
                                 ReadFailure.Missing.missing("/x", "no such path"))) {
            fatal = cause;
            fatalAt = reads + 1;
            var answer = send();

            assertThat(answer.code()).as(cause.message()).isEqualTo(2);
            assertThat(answer.err()).contains(cause.message());
        }

        fatal = null;
        uploaded = "not a sha256";
        assertThat(send().code()).isEqualTo(2);
        assertThat(submits).isEmpty();
    }

    @Test
    void withoutAKey_theSendingIsRefused() {
        var args = List.of("prove", repo.toString(), "--lane", "L1", "--base", "main");
        var answer = Cli.run(args, Refusal.auth("no key").<Env> result(), Fallback.NONE, proofs);

        assertThat(answer.code()).isEqualTo(2);
        assertThat(answer.err()).contains("no key");
    }

    @Test
    void anErrorAfterASeenFailure_staysFailed() {
        passedAllBut(0, 1);
        add(0, "FAILED");
        add(1, "RUNNING");
        fatal = ReadFailure.Auth.auth(401, "the key is refused");
        fatalAt = 2;
        var answer = send();

        assertThat(answer.code()).as(answer.out() + answer.err()).isEqualTo(10);
        assertThat(answer.out()).endsWith("FAILED " + proving.commit() + "\n");
        assertThat(answer.err()).contains("the key is refused");
    }

    @Test
    void aFailureSeenOnTheSecondRead_stopsTheSend() {
        passedAllBut(0, 1);
        add(1, "FAILED").hiddenAt = 1;
        var answer = send();

        assertThat(answer.code()).as(answer.out() + answer.err()).isEqualTo(10);
        assertThat(submits).isEmpty();
    }

    @Test
    void aFailureOfTheJobJustSent_stopsTheNextSend() {
        outcome = (job, attempt) -> "FAILED";

        assertThat(send().code()).isEqualTo(10);
        assertThat(submits).hasSize(1);
    }

    @Test
    void aRunWithAnotherBootstrapList_isNotTheJobs() {
        passedAllBut(0);
        var other = add(0, "PASSED");
        other.spec = withBootstrap(other.spec, "[\"other\"]");

        assertThat(send().code()).isZero();
        assertThat(submits).hasSize(1);
    }

    @Test
    void aPassedCommit_isNotHeadedByACompileError() {
        passedAllBut();
        add(0, "BOOTSTRAP").spec = spec(jobs.getFirst(), proving.commit(), List.of("-DskipTests"));
        add(1, "BOOTSTRAP");

        for (var answer : List.of(send(), run(env(), "--check", "--base", "main"))) {
            assertThat(answer.code()).as(answer.out() + answer.err()).isZero();
            assertThat(answer.out()).doesNotContain("does not compile");
        }
    }

    @Test
    void aCompileErrorOfARunThatDecidesNothing_isNotSaid() {
        passedAllBut(0, 1);
        add(0, "BOOTSTRAP");
        add(0, "FAILED");
        add(1, "BOOTSTRAP");
        add(1, "PASSED");
        add(2, "BOOTSTRAP").spec = spec(jobs.get(2), proving.commit(), List.of("-DskipTests"));
        var answer = run(env(), "--check", "--base", "main");

        assertThat(answer.code()).as(answer.out() + answer.err()).isEqualTo(10);
        assertThat(answer.out()).doesNotContain("does not compile");
    }

    @Test
    void aBaseThatMoved_isRefused_whateverElseTheLaneHolds() throws IOException, InterruptedException {
        moveTheBase();
        add(0, "PASSED").spec = spec(jobs.getFirst(), proving.commit(), List.of("-DskipTests"));
        refusedRows.add("r00000000001");
        var answer = send();

        assertThat(answer.code()).as(answer.out() + answer.err()).isEqualTo(2);
        assertThat(answer.err()).contains("the base moved");
        assertThat(submits).isEmpty();
    }

    private void moveTheBase() throws IOException, InterruptedException {
        git("switch", "main");
        write("lib/src/main/java/M.java", "class M {}");
        commit();
        git("switch", "work");
        proving = proofs.read(repo.toString(), "main", "HEAD").unwrap();
        jobs = proving.plan().required();
        assertThat(proving.baseMoved()).isNotEmpty();
    }

    @Test
    void again_sendsAnUndecidedJobOnceMore_andTheEarlierRunStaysInTheText() {
        passedAllBut(0);
        var earlier = add(0, "TIMEOUT");

        assertThat(send().code()).isEqualTo(20);
        assertThat(submits).isEmpty();

        var answer = again();

        assertThat(answer.code()).as(answer.out() + answer.err()).isZero();
        assertThat(submits).hasSize(1);
        assertThat(submits.getFirst().path("spec").path("mem_gi_b").asInt()).isEqualTo(jobs.getFirst().job().memoryGiB());
        assertThat(answer.out()).contains(earlier.id + ": FAILED(timeout)");
        assertThat(said).anyMatch(line -> line.contains("--again: job 1 "));
    }

    @Test
    void again_isSpentByOneRunByHand_acrossCommands() {
        passedAllBut(0);
        add(0, "TIMEOUT");
        outcome = (job, attempt) -> "TIMEOUT";

        assertThat(again().code()).isEqualTo(20);
        assertThat(submits).hasSize(1);
        assertThat(again().code()).isEqualTo(20);
        assertThat(submits).hasSize(1);
        assertThat(said).last().asString().contains("no undecided job may be sent again");
    }

    @Test
    void again_isNotSpentByTheRepeatTheCommandMadeItself() {
        passedAllBut(0);
        outcome = (job, attempt) -> "LOST";

        assertThat(send().code()).isEqualTo(20);
        assertThat(submits).hasSize(2);
        assertThat(again().code()).isEqualTo(20);
        assertThat(submits).hasSize(3);
        assertThat(again().code()).isEqualTo(20);
        assertThat(submits).hasSize(3);
    }

    @Test
    void again_isForJobsUndecidedWhenTheCommandStarts() {
        passedAllBut(0);
        add(0, "RUNNING").finishesAt = 3;
        runs.getLast().endsAs = "TIMEOUT";

        assertThat(again().code()).isEqualTo(20);
        assertThat(submits).isEmpty();
    }

    @Test
    void again_neverSendsAfterAFailedTest() {
        passedAllBut(0, 1);
        add(0, "TIMEOUT");
        add(1, "FAILED");

        assertThat(again().code()).isEqualTo(10);
        assertThat(submits).isEmpty();
    }

    @Test
    void again_neverSendsForARunThatCannotBeRead() {
        passedAllBut(0);
        add(0, "UNREADABLE");

        assertThat(again().code()).isEqualTo(20);
        assertThat(submits).isEmpty();
    }

    @Test
    void again_withCheckOrPlan_isRefused() {
        assertThat(run(env(), "--check", "--base", "main", "--again").code()).isEqualTo(2);
        assertThat(run(env(), "--plan", "--base", "main", "--again").code()).isEqualTo(2);
        assertThat(reads).isZero();
    }

    // ---- the controller in memory

    private BiFunction<Integer, Integer, String> outcome = (job, attempt) -> "PASSED";
    private Consumer<Run> stored = run -> {};
    private Result<Sources.Bundle> bundle;
    private int lostAnswers;
    private int killAtSubmit;
    private Duration killAtSleep;
    private boolean unreachable;
    private ReadFailure fatal;
    private int fatalAt;
    private int refuses;
    private String uploaded = "a".repeat(64);
    private final List<String> refusedRows = new ArrayList<>();

    private static final class Killed extends RuntimeException {}

    private static final class Run {
        private String id;
        private int job;
        private String spec;
        private String parent = "L1";
        private String original;
        private String outcome;
        private int finishesAt = Integer.MAX_VALUE;
        private String endsAs = "PASSED";
        private int hiddenAt;
        private int hiddenFrom = Integer.MAX_VALUE;
    }

    private Run add(int job, String kind) {
        var run = new Run();

        run.id = "t%011d".formatted(++issued);
        run.job = job;
        run.spec = spec(jobs.get(job), proving.commit(), List.of());
        run.outcome = kind;
        runs.add(run);

        return run;
    }

    private void passedAllBut(int... missing) {
        IntStream.range(0, jobs.size())
                 .filter(job -> IntStream.of(missing).noneMatch(left -> left == job))
                 .forEach(job -> add(job, "PASSED"));
    }

    private String served(Run run) {
        var job = jobs.get(run.job);
        var kind = run.outcome.equals("RUNNING") && reads >= run.finishesAt ? run.endsAs : run.outcome;
        var verdict = switch (kind) {
            case "PASSED" -> Verdict.Passed.passed().text();
            case "FAILED" -> Verdict.Failed.failed(FailureKind.TESTS).text();
            case "LOST" -> Verdict.Lost.lost(LostReason.HOST_OOM).text();
            case "TIMEOUT" -> Verdict.Failed.failed(FailureKind.TIMEOUT).text();
            case "OOM_OWN" -> Verdict.Failed.failed(FailureKind.OOM).text();
            case "BOOTSTRAP" -> Verdict.Failed.failed(FailureKind.RC).text();
            default -> null;
        };
        var record = switch (kind) {
            case "PASSED", "LOST", "TIMEOUT" -> record(job, 0, 0, false, "");
            case "FAILED" -> record(job, 1, 1, false, "");
            case "OOM_OWN" -> record(job, 0, 137, true, "");
            case "BOOTSTRAP" -> record(job, 0, 1, false, "[ERROR] /w/lib/src/main/java/L.java:[3,7] cannot find symbol");
            default -> null;
        };

        return "{\"id\":\"" + run.id + "\",\"state\":\"" + (kind.equals("UNREADABLE") ? "UNREADABLE" : "SEALED")
               + "\",\"submitted_at\":\"2026-12-02T10:00:00Z\",\"spec\":" + run.spec
               + (record == null ? "" : ",\"record\":" + record)
               + (verdict == null ? "" : ",\"verdict\":\"" + verdict + "\"")
               + (run.parent == null ? "" : ",\"parent\":\"" + run.parent + "\"")
               + (run.original == null ? "" : ",\"original\":\"" + run.original + "\"")
               + "}";
    }

    private Cli.Answer send() {
        return run(env(), "--lane", "L1", "--base", "main");
    }

    private Cli.Answer again() {
        return run(env(), "--lane", "L1", "--base", "main", "--again");
    }

    private Cli.Answer run(Env env, String... flags) {
        var args = Stream.concat(Stream.of("prove", repo.toString()), Stream.of(flags)).toList();

        return Cli.run(args, Result.success(env), Fallback.NONE, proofs);
    }

    private Unit slept(Duration duration) {
        if (duration.equals(killAtSleep)) {
            throw new Killed();
        }

        sleeps.add(duration);
        now = now.plus(duration);

        return Unit.unit();
    }

    private Unit heard(String line) {
        said.add(line);

        return Unit.unit();
    }

    private Env env() {
        return Env.env(new Controller(),
                       new Reads() {
                           @Override
                           public Result<TicketReading> ticket(String ticketId) {
                               throw new AssertionError("prove never polls a ticket");
                           }

                           @Override
                           public Result<List<String>> alarms() {
                               throw new AssertionError("prove never polls a ticket");
                           }
                       },
                       () -> now,
                       this::slept,
                       Option::none,
                       (_, _) -> {
                           throw new AssertionError("prove writes nothing");
                       },
                       (_, _) -> bundle == null
                                 ? Result.success(Sources.Bundle.bundle(proving.commit(), new byte[]{1}))
                                 : bundle,
                       ProtocolSubmitCodec.PROTOCOL)
                  .withProgress(this::heard);
    }

    private final class Controller implements Wire {
        @Override
        public Result<String> lane(String lane) {
            assertThat(lane).isEqualTo("prove-" + proving.commit());

            if (unreachable) {
                return ReadFailure.Unreachable.unreachable(0, "the controller is unreachable").result();
            }

            reads++;

            if (fatal != null && reads == fatalAt) {
                return fatal.result();
            }

            return Result.success(Stream.concat(refusedRows.stream().map(ProveSendTest::refusedRow),
                                                runs.stream()
                                                    .filter(run -> run.hiddenAt != reads && reads < run.hiddenFrom)
                                                    .map(ProveSendTest.this::served))
                                        .collect(Collectors.joining(",", "[", "]")));
        }

        @Override
        public Result<String> upload(byte[] content) {
            return Result.success(uploaded);
        }

        @Override
        public Result<String> submit(String body) {
            var sent = ProtocolJson.mapper().readTree(body).unwrap();

            if (killAtSubmit == submits.size() + 1) {
                throw new Killed();
            }

            if (refuses > 0) {
                refuses--;
                refusedRows.add("r%011d".formatted(++issued));

                return Refusal.usage("the controller refused the request (422): budget exceeds every host (ticket " + refusedRows.getLast() + ")").result();
            }

            var job = IntStream.range(0, jobs.size())
                               .filter(index -> ProtocolJson.mapper()
                                                            .readTree(spec(jobs.get(index), proving.commit(), List.of()))
                                                            .unwrap()
                                                            .path("args")
                                                            .equals(sent.path("spec").path("args"))
                                                && ProtocolJson.mapper()
                                                               .readTree(spec(jobs.get(index), proving.commit(), List.of()))
                                                               .unwrap()
                                                               .path("tests")
                                                               .equals(sent.path("spec").path("tests")))
                               .findFirst()
                               .orElseThrow();
            var attempt = (int) submits.stream()
                                       .filter(before -> before.path("spec")
                                                               .path("args")
                                                               .equals(sent.path("spec").path("args"))
                                                         && before.path("spec")
                                                                  .path("tests")
                                                                  .equals(sent.path("spec").path("tests")))
                                       .count();

            submits.add(sent);
            var run = add(job, outcome.apply(job, attempt));

            run.spec = sent.path("spec").toString();
            run.parent = sent.path("parent").asString();
            stored.accept(run);

            if (lostAnswers > 0) {
                lostAnswers--;

                return ReadFailure.Unreachable.unreachable(0, "answer lost").result();
            }

            return Result.success("{\"id\":\"" + run.id + "\",\"dedup\":false,\"text\":\"taken\"}");
        }

        @Override
        public Result<String> show(String id) {
            throw new AssertionError("prove reads the group");
        }

        @Override
        public Result<String> queue(Option<String> host, Option<String> state, Option<String> since) {
            throw new AssertionError("prove reads the group");
        }

        @Override
        public Result<String> hosts() {
            throw new AssertionError("prove reads the group");
        }

        @Override
        public Result<String> alarmsServed() {
            throw new AssertionError("prove reads the group");
        }

        @Override
        public Result<String> reports(String ticketId) {
            throw new AssertionError("no reports are read here");
        }

        @Override
        public Result<String> log(String id) {
            throw new AssertionError("prove reads the group");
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
            throw new AssertionError("prove cancels nothing");
        }
    }

    // ---- rows

    private static String refusedRow(String id) {
        return "{\"id\":\"" + id + "\",\"state\":\"SEALED\",\"lane\":\"prove\",\"last_seq\":0,\"priority\":0,"
               + "\"submitted_at\":\"2026-12-10T18:28:22.962661Z\",\"deadline\":\"2026-12-10T18:28:22.962661Z\",\"budget\":0,\"pin\":null,"
               + "\"source\":\"d350578b294f566c70bd7b8db53c0f211d234f0ed7f8dda6eebb6616d3259432\",\"spec\":null,\"record\":null,"
               + "\"verdict\":\"REFUSED(budget-over-score-bound)\",\"cause\":\"refused\",\"original\":null,\"rebooked_as\":null}";
    }

    private static String withBootstrap(String spec, String modules) {
        var tree = (tools.jackson.databind.node.ObjectNode) ProtocolJson.mapper().readTree(spec).unwrap();

        tree.set("bootstrap", ProtocolJson.mapper().readTree(modules).unwrap());

        return tree.toString();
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

    private static String record(Plan.Required required, int failed, int rc, boolean ownOom, String error) {
        Set<String> missing = Set.of();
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
                                               Exit.Exited.exited(rc),
                                               Option.some(rc),
                                               false,
                                               WindowKills.NONE,
                                               ownOom
                                               ? WindowDeltas.windowDeltas(1, List.of(), 0, 1, 1, 0, 0, false, false)
                                               : WindowDeltas.quiet(),
                                               counts,
                                               manifest,
                                               Summary.summary(List.of(), error, modules, List.of()),
                                               Option.none(),
                                               Option.none(),
                                               Option.none(),
                                               (error.isEmpty() ? Option.<String>none() : Option.some("bootstrap")),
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
