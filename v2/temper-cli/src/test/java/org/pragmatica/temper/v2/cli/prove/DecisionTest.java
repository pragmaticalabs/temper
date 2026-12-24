package org.pragmatica.temper.v2.cli.prove;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.verdict.FailureKind;
import org.pragmatica.temper.v2.cli.SubmitVerbs;
import org.pragmatica.temper.v2.protocol.record.FindingsAbsent;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.pragmatica.temper.v2.cli.prove.Records.clean;
import static org.pragmatica.temper.v2.cli.prove.Records.record;

/// The verdict: states of a job in the design's order, and the "tests ran" rule of a passed run.
class DecisionTest {
    private static final String REPO = "owner/repo";
    private static final String SHA = "a".repeat(40);
    private static final Plan.Required JOB = job(Map.of("lib", List.of("p.ATest", "p.BTest")), Set.of());

    static Plan.Required job(Map<String, List<String>> counted, Set<String> unread) {
        return Plan.Required.required(Plan.Job.job(List.of("lib"), Option.none(), 4, 30, List.of("--", "-pl", "lib", "test")),
                                      new TreeMap<>(counted),
                                      new TreeSet<>(unread));
    }

    private static GroupRun finished(String ticket, Verdict verdict, TicketRecord record) {
        return GroupRun.groupRun(ticket, ticket.charAt(1), Option.some(asBuilt()), Option.some(verdict), Option.some(record), false);
    }

    /// The spec `temper build` makes of these words, with the given kind.
    private static Spec built(String repo, String sha, String kind, String... words) {
        var raw = SubmitVerbs.buildSpec(Stream.concat(Stream.of("--mem", "4", "--deadline", "30"), Stream.of(words)).toList(), repo, sha)
                             .unwrap();
        var args = kind.equals("script") ? List.of("run.sh") : raw.args();

        return Spec.parse(RawSpec.rawSpec(repo, sha, kind, args, raw.tests(), raw.its(), raw.memGiB(), raw.repeat(), false,
                                          kind.equals("mutate") ? List.of("m1") : List.of(), false, raw.net(),
                                          raw.runDeadlineSeconds(), raw.bootstrap()),
                          1L << 40)
                   .unwrap();
    }

    private static Spec asBuilt() {
        return built(REPO, SHA, "build", "--", "-pl", "lib", "test");
    }

    /// A build of the commit that the job does not match.
    private static Spec filtered() {
        return built(REPO, SHA, "build", "--tests", "XTest", "--", "-pl", "lib", "test");
    }

    private static GroupRun of(Spec spec, String ticket, Option<Verdict> verdict, Option<TicketRecord> record) {
        return GroupRun.groupRun(ticket, ticket.charAt(1), Option.some(spec), verdict, record, false);
    }

    private static Decision grouped(GroupRun... runs) {
        return Decision.decide(Matching.matched(List.of(JOB), List.of(runs), REPO, SHA).unwrap(), 1);
    }

    private static GroupRun running(String ticket) {
        return GroupRun.groupRun(ticket, ticket.charAt(1), Option.none(), Option.none(), Option.none(), false);
    }

    private static GroupRun unreadable(String ticket) {
        return GroupRun.groupRun(ticket, ticket.charAt(1), Option.none(), Option.none(), Option.none(), true);
    }

    private static GroupRun passed(String ticket) {
        return finished(ticket, Verdict.Passed.passed(), record(clean()));
    }

    private static Decision decide(Plan.Required job, GroupRun... runs) {
        return Decision.decide(Matching.matching(List.of(Matching.Job.job(job, List.of(runs))), List.of()), 1);
    }

    private static Decision.State state(GroupRun... runs) {
        return decide(JOB, runs).jobs().getFirst().state();
    }

    private static String words(Decision.State state) {
        return state.getClass().getSimpleName() + (state instanceof Decision.State.Repeat repeat ? " " + repeat.memoryGiB() : "");
    }

    /// Every cause a finished run can end with, the state of a job with that one run, and the same with a failed test in it.
    static Stream<Arguments> causes() {
        return Stream.of(Arguments.of("product", Verdict.Failed.failed(FailureKind.RC), clean().rc(1), "Failed"),
                         Arguments.of("oom-own", Verdict.Failed.failed(FailureKind.OOM), clean().rc(137).ownOomKill(), "Repeat 6"),
                         Arguments.of("oom", Verdict.Lost.lost(LostReason.HOST_OOM), clean(), "Repeat 4"),
                         Arguments.of("archive failed", Verdict.Lost.lost(LostReason.ARCHIVE_FAILED), clean(), "Repeat 4"),
                         Arguments.of("docker restart", Verdict.Lost.lost(LostReason.DOCKER_RESTART), clean(), "Undecided"),
                         Arguments.of("orphaned", Verdict.Lost.lost(LostReason.UNIT_VANISHED), clean(), "Undecided"),
                         Arguments.of("killed", Verdict.Lost.lost(LostReason.SIGNAL), clean(), "Undecided"),
                         Arguments.of("docker unavailable", Verdict.Lost.lost(LostReason.DOCKER_UNAVAILABLE), clean(), "Undecided"),
                         Arguments.of("docker probe", Verdict.Lost.lost(LostReason.DOCKER_PROBE_INFRA), clean(), "Undecided"),
                         Arguments.of("timeout", Verdict.Failed.failed(FailureKind.TIMEOUT), clean(), "Undecided"),
                         Arguments.of("cancelled", Verdict.Cancelled.cancelled(), clean(), "Undecided"),
                         Arguments.of("expired", Verdict.Expired.expired(), clean(), "Undecided"),
                         Arguments.of("refused", Verdict.Refused.refused(RefusalReason.RAW_SELECTOR), clean(), "Undecided"),
                         Arguments.of("undecided", Verdict.Undecided.undecided(), clean(), "Undecided"),
                         Arguments.of("empty", Verdict.Empty.empty(), clean(), "Undecided"),
                         Arguments.of("bootstrap", Verdict.Failed.failed(FailureKind.RC), clean().cause("bootstrap").rc(1), "Undecided"),
                         Arguments.of("deps unresolved", Verdict.Failed.failed(FailureKind.RC), clean().cause("deps-unresolved").rc(1), "Undecided"),
                         Arguments.of("passed", Verdict.Passed.passed(), clean(), "Passed"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("causes")
    void states_theJobByTheCauseOfItsRun(String name, Verdict verdict, Records.Builder run, String expected) {
        assertThat(words(state(finished("t1", verdict, record(run))))).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("causes")
    void fails_byAFailedTest_whateverTheCause(String name, Verdict verdict, Records.Builder run, String expected) {
        var decided = decide(JOB, finished("t1", verdict, record(run.failedTest())));

        assertThat(words(decided.jobs().getFirst().state())).isEqualTo("Failed");
        assertThat(decided.outcome()).isEqualTo(Decision.Outcome.FAILED);
    }

    @Test
    void isNotSent_withoutARun() {
        assertThat(words(state())).isEqualTo("NotSent");
        assertThat(decide(JOB).outcome()).isEqualTo(Decision.Outcome.OPEN);
    }

    @Test
    void isOpen_whileARunIsNotFinished_evenBesideAPass() {
        assertThat(words(state(passed("t1"), running("t2")))).isEqualTo("Open");
        assertThat(words(state(finished("t1", Verdict.Running.running("agent"), record(clean()))))).isEqualTo("Open");
    }

    @Test
    void stepsMemoryUp_until16() {
        assertThat(Stream.of(4, 6, 8, 16).map(mem -> words(state(overMemory(mem)))))
            .containsExactly("Repeat 6", "Repeat 8", "Repeat 16", "Undecided");
    }

    private static GroupRun overMemory(int gib) {
        var raw = SubmitVerbs.buildSpec(List.of("--mem", String.valueOf(gib), "--deadline", "30", "--", "-pl", "lib", "test"),
                                        REPO,
                                        SHA)
                             .unwrap();
        var spec = Spec.parse(raw, 1L << 40).unwrap();

        return GroupRun.groupRun("t1", 1, Option.some(spec), Option.some(Verdict.Failed.failed(FailureKind.OOM)),
                                 Option.some(record(clean().rc(137).ownOomKill())), false);
    }

    @Test
    void spends_theRepeat_byAReplacementThatStandsAloneInTheList() {
        var replacement = GroupRun.groupRun("t2", 2, Option.none(), Option.some(Verdict.Lost.lost(LostReason.HOST_OOM)),
                                            Option.some(record(clean())), false, Option.some("t1"));

        assertThat(words(state(replacement))).isEqualTo("Undecided");
    }

    @Test
    void spends_theRepeat_byAReplacement() {
        var lost = Verdict.Lost.lost(LostReason.HOST_OOM);

        assertThat(words(state(finished("t1", lost, record(clean())), finished("t2", lost, record(clean()))))).isEqualTo("Undecided");
        assertThat(words(state(finished("t1", lost, record(clean())), passed("t2")))).isEqualTo("Passed");
    }

    private static GroupRun ended(String ticket, Verdict verdict, Option<String> original) {
        return GroupRun.groupRun(ticket, ticket.charAt(1), Option.some(asBuilt()), Option.some(verdict), Option.some(record(clean())), false, original);
    }

    private static String again(GroupRun... runs) {
        var matching = Matching.matching(List.of(Matching.Job.job(JOB, List.of(runs))), List.of());

        return Decision.again(matching) + " " + words(Decision.decide(matching, 1, Decision.again(matching)).jobs().getFirst().state());
    }

    /// A run by hand is one that neither the controller nor the command made by itself.
    @Test
    void counts_theRunByHand_apartFromTheRepeatsMadeByThemselves() {
        var timeout = Verdict.Failed.failed(FailureKind.TIMEOUT);
        var lost = Verdict.Lost.lost(LostReason.HOST_OOM);
        var orphaned = Verdict.Lost.lost(LostReason.UNIT_VANISHED);
        Option<String> none = Option.none();

        assertThat(again(ended("t1", timeout, none))).isEqualTo("[0] Repeat 4");
        assertThat(again(ended("t1", timeout, none), ended("t2", timeout, none))).isEqualTo("[] Undecided");
        assertThat(again(ended("t1", lost, none), ended("t2", lost, none))).isEqualTo("[0] Repeat 4");
        assertThat(again(ended("t1", lost, none), ended("t2", lost, none), ended("t3", lost, none))).isEqualTo("[] Undecided");
        assertThat(again(ended("t2", orphaned, Option.some("t1")))).isEqualTo("[0] Repeat 4");
        assertThat(again(ended("t2", orphaned, Option.some("t1")), ended("t4", orphaned, Option.some("t3")))).isEqualTo("[] Undecided");
        assertThat(again(ended("t1", lost, none), ended("t2", lost, Option.some("t1")), ended("t3", lost, none))).isEqualTo("[] Undecided");
        assertThat(again(ended("t1", lost, none))).as("the command repeats it by itself").isEqualTo("[] Repeat 4");
        assertThat(again(overMemory(16))).isEqualTo("[0] Repeat 16");
    }

    @Test
    void isUndecided_byAnUnreadableRun_evenBesideAPass() {
        assertThat(words(state(passed("t1"), unreadable("t2")))).isEqualTo("Undecided");
    }

    @Test
    void stays_failed_besideALaterPass() {
        var failed = finished("t1", Verdict.Failed.failed(FailureKind.TESTS), record(clean().failedTest()));

        assertThat(words(state(failed, passed("t2")))).isEqualTo("Failed");
    }

    /// #576: a test failed in a run booked below the memory asked; the controller repeated it, so only the replacement counts.
    private static GroupRun outOfHeap(Spec spec, String ticket) {
        return of(spec, ticket, Option.some(Verdict.Failed.failed(FailureKind.OOM)), Option.some(record(clean().rc(1).failedTest())));
    }

    private static GroupRun replacing(String original, Spec spec, Verdict verdict, TicketRecord record) {
        return GroupRun.groupRun("t2", 50, Option.some(spec), Option.some(verdict), Option.some(record), false, Option.some(original));
    }

    @Test
    void ignores_aFailedTestOfARunTheControllerReplaced() {
        var decided = grouped(outOfHeap(asBuilt(), "t1"), replacing("t1", asBuilt(), Verdict.Passed.passed(), record(clean())));

        assertThat(words(decided.jobs().getFirst().state())).isEqualTo("Passed");
        assertThat(decided.outcome()).isEqualTo(Decision.Outcome.PASSED);
        assertThat(decided.against()).isEmpty();
    }

    @Test
    void ignores_aFailedTestOfAReplacedRunThatNoJobMatches() {
        var decided = grouped(passed("t0"), outOfHeap(filtered(), "t1"), replacing("t1", filtered(), Verdict.Passed.passed(), record(clean())));

        assertThat(decided.outcome()).isEqualTo(Decision.Outcome.PASSED);
    }

    @Test
    void fails_byAFailedTestOfTheReplacement_andOfARunNobodyReplaced() {
        var red = Verdict.Failed.failed(FailureKind.TESTS);

        assertThat(grouped(outOfHeap(asBuilt(), "t1"), replacing("t1", asBuilt(), red, record(clean().failedTest()))).outcome())
                .isEqualTo(Decision.Outcome.FAILED);
        assertThat(grouped(outOfHeap(asBuilt(), "t1"), replacing("t9", asBuilt(), Verdict.Passed.passed(), record(clean()))).outcome())
                .isEqualTo(Decision.Outcome.FAILED);
    }

    @Test
    void lists_allRunsOldestFirst() {
        assertThat(decide(JOB, passed("t1"), passed("t2")).jobs().getFirst().runs()).extracting(GroupRun::ticket)
                                                                                    .containsExactly("t1", "t2");
    }

    private static Decision.Judged judged(Plan.Required job, Records.Builder run) {
        return decide(job, finished("t1", Verdict.Passed.passed(), record(run))).jobs().getFirst();
    }

    private static String reason(Decision.Judged judged) {
        return judged.state() instanceof Decision.State.Undecided undecided ? undecided.reason() : words(judged.state());
    }

    @Test
    void blocks_aCountedClassThatDidNotReport_byName() {
        assertThat(reason(judged(JOB, clean().reported("p.ATest")))).contains("p.BTest").doesNotContain("p.ATest");
    }

    @Test
    void counts_aClassOfWhichOnlyANestedOneReported() {
        assertThat(words(judged(JOB, clean().reported("p.ATest", "p.BTest$Inner", "p.Extra")).state())).isEqualTo("Passed");
        assertThat(reason(judged(JOB, clean().reported("p.ATest", "p.BTestOther")))).contains("p.BTest");
    }

    @Test
    void remarks_aMissingClass_ofAModuleWithANotUnderstoodLine() {
        var judged = judged(job(Map.of("lib", List.of("p.ATest", "p.BTest")), Set.of("lib")), clean().reported("p.ATest"));

        assertThat(words(judged.state())).isEqualTo("Passed");
        assertThat(judged.remarks()).containsExactly("p.BTest");
    }

    @Test
    void blocks_aModuleThatRanNoTest() {
        assertThat(reason(judged(JOB, clean().module("lib", 2, 2)))).contains("lib ran no test");
        assertThat(reason(judged(JOB, clean().module("other", 2, 0)))).contains("lib ran no test");
        assertThat(words(judged(job(Map.of("", List.of("p.ATest", "p.BTest")), Set.of()), clean().module(".", 2, 0)).state()))
            .isEqualTo("Passed");
    }

    @Test
    void blocks_aRecordWithoutAManifest() {
        assertThat(reason(judged(JOB, clean().reported()))).contains("no manifest");
    }

    /// The host reads every report before it cuts the archive, so a cut takes nothing from the counts or the class list.
    @Test
    void passes_aRunWhoseArchivedReportsWereCut() {
        assertThat(words(judged(JOB, clean().cut()).state())).isEqualTo("Passed");
    }

    @Test
    void blocks_aRecordWhoseFindingsWereNotRead_forEveryJob() {
        var unread = clean().findingsAbsent(FindingsAbsent.unreadable("torn file"));

        assertThat(reason(judged(JOB, unread))).contains("unreadable: torn file").doesNotContain("ran no test");
        assertThat(reason(judged(job(Map.of(), Set.of()), unread))).contains("unreadable: torn file");
    }

    @Test
    void blocks_aRecordThatSaysFindingsAbsent_besideFullCountsAndClassLists() {
        var full = record(clean().findingsAbsentBesideFindings(FindingsAbsent.unreadable("torn file")));

        assertThat(full.counts().surefire().testcases()).isPositive();
        assertThat(full.manifest().reported()).containsExactlyInAnyOrder("p.ATest", "p.BTest");
        assertThat(reason(decide(JOB, finished("t1", Verdict.Passed.passed(), full)).jobs().getFirst()))
            .contains("unreadable: torn file");
    }

    @Test
    void isUndecided_byAPassWithoutASpec_andSaysWhy() {
        var bare = GroupRun.groupRun("t1", 1, Option.none(), Option.some(Verdict.Passed.passed()), Option.some(record(clean())), false);

        assertThat(reason(decide(JOB, bare).jobs().getFirst())).contains("the controller did not say what was built");
        assertThat(decide(JOB, bare).outcome()).isEqualTo(Decision.Outcome.UNDECIDED);
    }

    @Test
    void passes_byARunWithASpec_besideAPassWithout() {
        var bare = GroupRun.groupRun("t2", 2, Option.none(), Option.some(Verdict.Passed.passed()), Option.some(record(clean())), false);

        assertThat(decide(JOB, passed("t1"), bare).outcome()).isEqualTo(Decision.Outcome.PASSED);
    }

    @Test
    void fails_byATestsVerdictWithoutARecord_besideALaterPass() {
        var bare = of(asBuilt(), "t1", Option.some(Verdict.Failed.failed(FailureKind.TESTS)), Option.none());
        var decided = decide(JOB, bare, passed("t2"));

        assertThat(words(decided.jobs().getFirst().state())).isEqualTo("Failed");
        assertThat(decided.outcome()).isEqualTo(Decision.Outcome.FAILED);
    }

    static Stream<Arguments> ordinaryBuildsOfNoJob() {
        var tests = Verdict.Failed.failed(FailureKind.TESTS);
        var rc = Verdict.Failed.failed(FailureKind.RC);
        var failed = Option.some(record(clean().failedTest()));
        Option<TicketRecord> none = Option.none();
        var green = Decision.Outcome.PASSED;
        var red = Decision.Outcome.FAILED;
        var held = Decision.Outcome.OPEN;

        return Stream.of(Arguments.of("failed test", Option.some(rc), failed, Decision.Effect.FAILED, red),
                         Arguments.of("tests verdict, no record", Option.some(tests), none, Decision.Effect.FAILED, red),
                         Arguments.of("running with a failed test", Option.some(Verdict.Running.running("agent")), failed,
                                      Decision.Effect.FAILED, red),
                         Arguments.of("waiting", Option.none(), none, Decision.Effect.HOLDS_OPEN, held),
                         Arguments.of("running", Option.some(Verdict.Running.running("agent")), none, Decision.Effect.HOLDS_OPEN, held),
                         Arguments.of("overdue", Option.some(Verdict.Overdue.overdue()), none, Decision.Effect.HOLDS_OPEN, held),
                         Arguments.of("compile failure", Option.some(rc), Option.some(record(clean().rc(1))), Decision.Effect.NONE, green),
                         Arguments.of("lost", Option.some(Verdict.Lost.lost(LostReason.HOST_OOM)), none, Decision.Effect.NONE, green),
                         Arguments.of("cancelled", Option.some(Verdict.Cancelled.cancelled()), none, Decision.Effect.NONE, green),
                         Arguments.of("passed", Option.some(Verdict.Passed.passed()), Option.some(record(clean())),
                                      Decision.Effect.NONE, green));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("ordinaryBuildsOfNoJob")
    void reads_anOrdinaryBuildThatNoJobMatches(String name,
                                               Option<Verdict> verdict,
                                               Option<TicketRecord> record,
                                               Decision.Effect effect,
                                               Decision.Outcome outcome) {
        var decided = grouped(passed("t1"), of(filtered(), "t2", verdict, record));

        assertThat(decided.noJob()).extracting(found -> found.run().ticket(), Decision.NoJob::effect)
                                   .containsExactly(tuple("t2", effect));
        assertThat(decided.outcome()).isEqualTo(outcome);
        assertThat(words(decided.jobs().getFirst().state())).isEqualTo("Passed");
    }

    static Stream<Arguments> unreadableOrdinaryBuilds() {
        var rc = Verdict.Failed.failed(FailureKind.RC);
        Option<TicketRecord> none = Option.none();

        return Stream.of(Arguments.of("nothing read", Option.none(), none, Decision.Effect.HOLDS_OPEN, Decision.Outcome.UNDECIDED),
                         Arguments.of("a verdict without a failed test", Option.some(rc), none, Decision.Effect.HOLDS_OPEN,
                                      Decision.Outcome.UNDECIDED),
                         Arguments.of("a failed test", Option.none(), Option.some(record(clean().failedTest())), Decision.Effect.FAILED,
                                      Decision.Outcome.FAILED));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unreadableOrdinaryBuilds")
    void reads_anUnreadableOrdinaryBuildThatNoJobMatches(String name,
                                                         Option<Verdict> verdict,
                                                         Option<TicketRecord> record,
                                                         Decision.Effect effect,
                                                         Decision.Outcome outcome) {
        var unread = GroupRun.groupRun("t2", 2, Option.some(filtered()), verdict, record, true);
        var decided = grouped(passed("t1"), unread);

        assertThat(decided.noJob()).extracting(found -> found.run().ticket(), Decision.NoJob::effect)
                                   .containsExactly(tuple("t2", effect));
        assertThat(decided.outcome()).isEqualTo(outcome);
    }

    static Stream<Arguments> runsThatNeverCount() {
        var words = new String[]{"--", "-pl", "lib", "test"};

        return Stream.of(Arguments.of("mutant", built(REPO, SHA, "mutate", words)),
                         Arguments.of("script", built(REPO, SHA, "script", words)),
                         Arguments.of("exec", built(REPO, SHA, "exec", words)),
                         Arguments.of("another commit", built(REPO, "b".repeat(40), "build", words)),
                         Arguments.of("another repository", built("owner/other", SHA, "build", words)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("runsThatNeverCount")
    void ignores_whatIsNoOrdinaryBuildOfTheCommit(String name, Spec spec) {
        var failed = of(spec, "t2", Option.some(Verdict.Failed.failed(FailureKind.TESTS)), Option.some(record(clean().failedTest())));
        var waiting = of(spec, "t3", Option.none(), Option.none());
        var decided = grouped(passed("t1"), failed, waiting);

        assertThat(decided.noJob()).extracting(found -> found.run().ticket(), Decision.NoJob::effect)
                                   .containsExactly(tuple("t2", Decision.Effect.NONE), tuple("t3", Decision.Effect.NONE));
        assertThat(decided.outcome()).isEqualTo(Decision.Outcome.PASSED);
    }

    @Test
    void failsRatherThanStaysOpen_andListsEveryRunOfNoJobOldestFirst() {
        var other = built(REPO, "b".repeat(40), "build", "--", "-pl", "lib", "test");
        var decided = grouped(of(filtered(), "t3", Option.some(Verdict.Failed.failed(FailureKind.TESTS)), Option.none()),
                              of(filtered(), "t1", Option.none(), Option.none()),
                              of(other, "t2", Option.none(), Option.none()));

        assertThat(decided.noJob()).extracting(found -> found.run().ticket(), Decision.NoJob::effect)
                                   .containsExactly(tuple("t1", Decision.Effect.HOLDS_OPEN),
                                                    tuple("t2", Decision.Effect.NONE),
                                                    tuple("t3", Decision.Effect.FAILED));
        assertThat(decided.outcome()).isEqualTo(Decision.Outcome.FAILED);
    }

    static Stream<Arguments> secondJobs() {
        var lost = Verdict.Lost.lost(LostReason.HOST_OOM);

        return Stream.of(Arguments.of("NotSent", List.of(), Decision.Outcome.OPEN),
                         Arguments.of("Open", List.of(running("t2")), Decision.Outcome.OPEN),
                         Arguments.of("Repeat 4", List.of(finished("t2", lost, record(clean()))), Decision.Outcome.OPEN),
                         Arguments.of("Failed", List.of(finished("t2", Verdict.Failed.failed(FailureKind.TESTS), record(clean().failedTest()))),
                                      Decision.Outcome.FAILED),
                         Arguments.of("Undecided", List.of(unreadable("t2")), Decision.Outcome.UNDECIDED),
                         Arguments.of("Passed", List.of(passed("t2")), Decision.Outcome.PASSED));
    }

    @ParameterizedTest(name = "passed and {0}")
    @MethodSource("secondJobs")
    void needs_everyJobPassed(String state, List<GroupRun> second, Decision.Outcome outcome) {
        var matching = Matching.matching(List.of(Matching.Job.job(JOB, List.of(passed("t1"))), Matching.Job.job(JOB, second)),
                                         List.of());
        var decided = Decision.decide(matching, 1);

        assertThat(words(decided.jobs().getLast().state())).isEqualTo(state);
        assertThat(decided.outcome()).isEqualTo(outcome);
    }

    @Test
    void isOpen_byAnOverdueRunBesideAPass() {
        var overdue = finished("t2", Verdict.Overdue.overdue(), record(clean()));

        assertThat(words(state(passed("t1"), overdue))).isEqualTo("Open");
    }

    @Test
    void isUndecided_withNoJobThatHasTests() {
        var compile = job(Map.of(), Set.of());

        assertThat(words(judged(compile, clean().reported()).state())).isEqualTo("Passed");
        assertThat(decide(compile, passed("t1")).outcome()).isEqualTo(Decision.Outcome.UNDECIDED);
        assertThat(decide(JOB, passed("t1")).outcome()).isEqualTo(Decision.Outcome.PASSED);
    }
}
