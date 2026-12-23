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
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.prove.Records.clean;
import static org.pragmatica.temper.v2.cli.prove.Records.record;

/// The verdict: states of a job in the design's order, and the "tests ran" rule of a passed run.
class DecisionTest {
    private static final Plan.Required JOB = job(Map.of("lib", List.of("p.ATest", "p.BTest")), Set.of());

    static Plan.Required job(Map<String, List<String>> counted, Set<String> unread) {
        return Plan.Required.required(Plan.Job.job(List.of("lib"), Option.none(), 4, 30, List.of()),
                                      new TreeMap<>(counted),
                                      new TreeSet<>(unread));
    }

    private static GroupRun finished(String ticket, Verdict verdict, TicketRecord record) {
        return GroupRun.groupRun(ticket, ticket.charAt(1), Option.none(), Option.some(verdict), Option.some(record), false);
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
        assertThat(decide(JOB).outcome()).isEqualTo(Decision.Outcome.UNDECIDED);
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
                                        "owner/repo",
                                        "a".repeat(40))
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

    @Test
    void isUndecided_byAnUnreadableRun_evenBesideAPass() {
        assertThat(words(state(passed("t1"), unreadable("t2")))).isEqualTo("Undecided");
    }

    @Test
    void stays_failed_besideALaterPass() {
        var failed = finished("t1", Verdict.Failed.failed(FailureKind.TESTS), record(clean().failedTest()));

        assertThat(words(state(failed, passed("t2")))).isEqualTo("Failed");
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
    void blocks_aRecordWithoutAManifest_orWithCutReports() {
        assertThat(reason(judged(JOB, clean().reported()))).contains("no manifest");
        assertThat(reason(judged(JOB, clean().cut()))).contains("reports were cut");
    }

    @Test
    void isUndecided_withNoJobThatHasTests() {
        var compile = job(Map.of(), Set.of());

        assertThat(words(judged(compile, clean().reported()).state())).isEqualTo("Passed");
        assertThat(decide(compile, passed("t1")).outcome()).isEqualTo(Decision.Outcome.UNDECIDED);
        assertThat(decide(JOB, passed("t1")).outcome()).isEqualTo(Decision.Outcome.PASSED);
    }
}
