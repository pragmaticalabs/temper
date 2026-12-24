package org.pragmatica.temper.v2.controller;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.Counts.PluginCount;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.record.ManifestResult;
import org.pragmatica.temper.v2.protocol.record.MutantOutcome;
import org.pragmatica.temper.v2.protocol.record.MutateBlock;
import org.pragmatica.temper.v2.protocol.record.Summary;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.verdict.Rebook;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;


/// temper#576, the run side: a build or mutate ticket that hit its own limit (kernel kill, or a JVM's OutOfMemoryError) and was booked below what it asked is booked again once, with what it asked.
/// Never over a failed testcase (#553), never twice, never after a cancel (#569), never when it was booked at what it asked.
class RebookUnderBookedOomCoreTest {
    private static final PluginCount GREEN = PluginCount.pluginCount(3, 0);
    private static final PluginCount ONE_FAILED = PluginCount.pluginCount(3, 1);
    private static final WindowDeltas OWN_KILL = WindowDeltas.windowDeltas(0, List.of(), 0, 1, 1, 0, 0, false, false);

    private static Spec specOf(String kind, Option<Integer> memGiB) {
        return Spec.parse(RawSpec.rawSpec("pragmaticalabs/temper",
                                          SHA,
                                          kind,
                                          kind.equals("mutate") ? List.of() : List.of("verify"),
                                          List.of(),
                                          List.of(),
                                          memGiB,
                                          1,
                                          false,
                                          kind.equals("mutate") ? List.of("m1") : List.of(),
                                          false,
                                          "host",
                                          Option.none()),
                          64 * GIB)
                   .unwrap();
    }

    private static Ticket ticket(String kind, Option<Integer> memGiB, long budget, Option<RebookLink> link) {
        var from = submission("t00000000001", 0, 2, 0, 3600);

        return Ticket.waiting(Submission.submission(from.id(), specOf(kind, memGiB), 0, from.submittedAt(), from.deadline(), budget, Option.none(), from.source(), Option.none(), link));
    }

    private static Ticket under(String kind) {
        return ticket(kind, Option.none(), 2 * GIB, Option.none());
    }

    private static Option<RebookLink> link() {
        return Option.some(RebookLink.rebookLink(id("original0001"), Option.some(host("h1")), false, false));
    }

    private static TicketRecord record(Exit exit, Option<Integer> rc, WindowKills kills, WindowDeltas deltas, Option<String> cause, Counts counts, boolean cancelled) {
        return record(exit, rc, kills, deltas, cause, counts, cancelled, Option.none());
    }

    private static TicketRecord record(Exit exit, Option<Integer> rc, WindowKills kills, WindowDeltas deltas, Option<String> cause, Counts counts, boolean cancelled, Option<MutateBlock> mutate) {
        return TicketRecord.ticketRecord(id("t00000000001"), Option.none(), "h1", 1, "v1", at(0), Option.some(at(1)), Option.some(at(2)), Option.some(at(3)),
                                         Option.none(), exit, rc, cancelled, kills, deltas, counts, ManifestResult.unspecified(),
                                         Summary.empty(), mutate, Option.none(), Option.none(), cause, Option.none(), Option.none(), Option.none(),
                                         Option.none(), Option.none())
                           .unwrap();
    }

    private static TicketRecord ownKill(Counts counts, boolean cancelled) {
        return record(Exit.Exited.exited(1), Option.some(1), WindowKills.OWN, OWN_KILL, Option.none(), counts, cancelled);
    }

    private static TicketRecord ownKill() {
        return ownKill(Counts.none(), false);
    }

    private static TicketRecord jvmOome() {
        return jvmOome(Counts.none(), false);
    }

    private static TicketRecord jvmOome(Counts counts, boolean cancelled) {
        return record(Exit.Exited.exited(1), Option.some(1), WindowKills.NONE, WindowDeltas.quiet(), Option.some("oom-jvm; java.lang.OutOfMemoryError: Java heap space"), counts, cancelled);
    }

    private static Option<Long> rebookedBudget(Ticket ticket, TicketRecord record) {
        var seal = Rebooks.causeOf(ticket, record).unwrap();

        return Rebooks.replacing(ticket, seal, Option.some(host("h1")), at(4)).map(booked -> booked.unwrap().budget());
    }

    private static boolean exhausted(Ticket ticket, TicketRecord record) {
        return Rebooks.exhausted(ticket, Rebooks.causeOf(ticket, record).unwrap());
    }

    @ParameterizedTest
    @CsvSource({"build", "mutate"})
    void anOwnKillOrAJvmOomBelowAsked_isBookedAgainAtAsked(String kind) {
        assertThat(Rebooks.causeOf(under(kind), ownKill()).unwrap().cause()).as("control").isEqualTo(TicketCause.OOM_OWN);
        assertThat(rebookedBudget(under(kind), ownKill())).isEqualTo(Option.some(4 * GIB));
        assertThat(Rebooks.causeOf(under(kind), jvmOome()).unwrap().cause()).as("control").isEqualTo(TicketCause.OOM_JVM);
        assertThat(rebookedBudget(under(kind), jvmOome())).isEqualTo(Option.some(4 * GIB));
    }

    /// C-T-MEMBOOK am1 item 2: the driver ends INCOMPLETE (15) with the killed mutant's row `OOM` (no verdict), and the counts are the green control's.
    @Test
    void aMutateWithAMutantKilledAtALimit_isBookedAgainAtAsked() {
        var block = Option.some(MutateBlock.mutateBlock(Map.of("m1", MutantOutcome.OOM)));
        var killed = record(Exit.Exited.exited(15), Option.some(15), WindowKills.OWN, OWN_KILL, Option.none(), Counts.counts(GREEN, GREEN), false, block);

        assertThat(rebookedBudget(under("mutate"), killed)).isEqualTo(Option.some(4 * GIB));
        assertThat(rebookedBudget(ticket("mutate", Option.none(), 4 * GIB, Option.none()), killed)).isEqualTo(Option.none());
    }

    @Test
    void theAskedMemoryIsMemGiBWhenGiven() {
        assertThat(rebookedBudget(ticket("build", Option.some(8), 6 * GIB, Option.none()), ownKill())).isEqualTo(Option.some(8 * GIB));
    }

    @Test
    void aTicketBookedAtAsked_isNeverBookedAgain() {
        assertThat(rebookedBudget(ticket("build", Option.some(8), 8 * GIB, Option.none()), ownKill())).isEqualTo(Option.none());
        assertThat(rebookedBudget(ticket("build", Option.none(), 4 * GIB, Option.none()), ownKill())).isEqualTo(Option.none());
        assertThat(Rebooks.causeOf(ticket("build", Option.none(), 4 * GIB, Option.none()), ownKill()).unwrap().rebook()).isEqualTo(Rebook.NO);
    }

    @Test
    void anExec_isNeverBookedAgain() {
        assertThat(rebookedBudget(ticket("exec", Option.some(8), 2 * GIB, Option.none()), ownKill())).isEqualTo(Option.none());
    }

    @Test
    void aFailedTestcase_isNeverRebooked() {
        assertThat(rebookedBudget(under("build"), ownKill(Counts.counts(ONE_FAILED, GREEN), false))).isEqualTo(Option.none());
        assertThat(rebookedBudget(under("build"), ownKill(Counts.counts(GREEN, ONE_FAILED), false))).isEqualTo(Option.none());
    }

    /// C-T-MEMBOOK am2 (CTO): a JVM takes its default heap from the booked limit, so a test that fails under a JVM's OutOfMemoryError below asked is no result of the product: one repeat at asked. At asked it is a result.
    @ParameterizedTest
    @CsvSource({"build", "mutate"})
    void aTestThatFailedUnderAJvmOomBelowAsked_isBookedAgainAtAsked_once(String kind) {
        var failed = jvmOome(Counts.counts(ONE_FAILED, GREEN), false);

        assertThat(Rebooks.causeOf(under(kind), failed).unwrap().cause()).as("control").isEqualTo(TicketCause.OOM_JVM);
        assertThat(rebookedBudget(under(kind), failed)).isEqualTo(Option.some(4 * GIB));
        assertThat(rebookedBudget(ticket(kind, Option.none(), 4 * GIB, Option.none()), failed)).as("at asked it stands").isEqualTo(Option.none());
        assertThat(rebookedBudget(ticket(kind, Option.none(), 2 * GIB, link()), failed)).as("never twice").isEqualTo(Option.none());
        assertThat(rebookedBudget(under(kind), jvmOome(Counts.counts(ONE_FAILED, GREEN), true))).as("cancelled").isEqualTo(Option.none());
    }

    @Test
    void aCancelledRun_isNeverRebooked() {
        assertThat(rebookedBudget(under("build"), ownKill(Counts.none(), true))).isEqualTo(Option.none());
    }

    @Test
    void aRebook_isNeverRebookedAgain_andIsExhaustedOnlyWhileItIsStillBookedBelowAsked() {
        var below = ticket("build", Option.none(), 2 * GIB, link());
        var at = ticket("build", Option.none(), 4 * GIB, link());

        assertThat(rebookedBudget(below, ownKill())).isEqualTo(Option.none());
        assertThat(exhausted(below, ownKill())).isTrue();
        assertThat(exhausted(at, ownKill())).as("the second kill at asked is the ticket's own").isFalse();
    }

    /// The re-book is the last run, so a learned booking must not limit it: a kill there would end the ticket with no run at asked.
    @ParameterizedTest
    @CsvSource({"build", "mutate"})
    void aRunLostBelowAsked_isBookedAgainAtAsked(String kind) {
        var lost = record(Exit.Lost.lost(LostReason.UNIT_VANISHED), Option.none(), WindowKills.NONE, WindowDeltas.quiet(), Option.none(), Counts.none(), false);

        assertThat(rebookedBudget(under(kind), lost)).isEqualTo(Option.some(4 * GIB));
    }

    @Test
    void aHostsMemoryLoss_isNotTheTicketsOwnLimit_andIsBookedAgain() {
        var lost = record(Exit.Lost.lost(LostReason.HOST_OOM), Option.none(), WindowKills.HOST_OOM, WindowDeltas.quiet(), Option.none(), Counts.none(), false);

        assertThat(Rebooks.causeOf(under("build"), lost).unwrap().underBooked()).isFalse();
        assertThat(rebookedBudget(under("build"), lost)).isEqualTo(Option.some(4 * GIB));
    }

    /// The kernel's counters of a victim: `oom_kill` 1 and `oom` 0 in its own cgroup, `oom` 1 at the limit of `temper.slice`.
    private static final WindowDeltas NEIGHBOURS_KILL = WindowDeltas.windowDeltas(1, List.of(), 1, 0, 1, 0, 0, false, false);
    private static final WindowDeltas KILL_ELSEWHERE = WindowDeltas.windowDeltas(1, List.of(), 1, 0, 0, 0, 0, false, false);

    private static TicketRecord sliceKill(WindowKills window, WindowDeltas deltas, Counts counts, boolean cancelled) {
        return record(Exit.Exited.exited(1), Option.some(1), window, deltas, Option.none(), counts, cancelled);
    }

    /// At asked, so only the neighbour's kill can book it again.
    private static Ticket atAsked(String kind, Option<RebookLink> link) {
        return ticket(kind, Option.some(4), 4 * GIB, link);
    }

    @ParameterizedTest
    @CsvSource({"build,QUEUE_OOM", "mutate,QUEUE_OOM", "exec,QUEUE_OOM", "build,HOST_OOM", "mutate,HOST_OOM"})
    void aRunKilledForItsNeighbours_isBookedAgain_alsoOverATestThatFailedAroundTheKill(String kind, WindowKills window) {
        for (var counts : List.of(Counts.none(), Counts.counts(ONE_FAILED, GREEN), Counts.counts(GREEN, ONE_FAILED))) {
            var killed = sliceKill(window, NEIGHBOURS_KILL, counts, false);

            assertThat(Rebooks.causeOf(atAsked(kind, Option.none()), killed).unwrap().cause()).isEqualTo(TicketCause.OOM);
            assertThat(rebookedBudget(atAsked(kind, Option.none()), killed)).isEqualTo(Option.some(4 * GIB));
        }
    }

    @Test
    void aMutateWhoseMutantANeighbourKilled_isBookedAgain_andItsRowIsNoResult() {
        var block = Option.some(MutateBlock.mutateBlock(Map.of("m1", MutantOutcome.OOM)));
        var killed = record(Exit.Exited.exited(15), Option.some(15), WindowKills.QUEUE_OOM, NEIGHBOURS_KILL, Option.none(), Counts.counts(GREEN, GREEN), false, block);

        assertThat(rebookedBudget(atAsked("mutate", Option.none()), killed)).isEqualTo(Option.some(4 * GIB));
    }

    @Test
    void aRunThatLostNoProcess_keepsItsFailedTestcase() {
        assertThat(rebookedBudget(atAsked("build", Option.none()), sliceKill(WindowKills.QUEUE_OOM, KILL_ELSEWHERE, Counts.counts(ONE_FAILED, GREEN), false))).isEqualTo(Option.none());
        assertThat(rebookedBudget(atAsked("build", Option.none()), sliceKill(WindowKills.QUEUE_OOM, KILL_ELSEWHERE, Counts.none(), false))).isEqualTo(Option.some(4 * GIB));
    }

    @Test
    void aCancelledOrSecondNeighboursKill_isNotBookedAgain() {
        var killed = sliceKill(WindowKills.QUEUE_OOM, NEIGHBOURS_KILL, Counts.none(), false);

        assertThat(rebookedBudget(atAsked("build", Option.none()), sliceKill(WindowKills.QUEUE_OOM, NEIGHBOURS_KILL, Counts.none(), true))).isEqualTo(Option.none());
        assertThat(rebookedBudget(atAsked("build", link()), killed)).isEqualTo(Option.none());
        assertThat(exhausted(atAsked("build", link()), killed)).isTrue();
    }
}
