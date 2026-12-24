package org.pragmatica.temper.v2.controller;

import java.util.List;
import java.util.Map;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.LearnedBooking.Past;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.record.ManifestResult;
import org.pragmatica.temper.v2.protocol.record.MutantOutcome;
import org.pragmatica.temper.v2.protocol.record.MutateBlock;
import org.pragmatica.temper.v2.protocol.record.Summary;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.verdict.FailureKind;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// #576, the CTO's rule, one row per sentence.
class LearnedBookingCoreTest {
    private static final long G = 1L << 30;
    private static final Past NONE = Past.past(Option.none(), Option.none());

    /// The booking after one completed run that used `use`.
    private static long build(long asked, long use) {
        return LearnedBooking.booking(asked, JobKind.BUILD, false, Past.past(Option.some(use), Option.none()));
    }

    @Test
    void booking_isOneAndFourTenthsOfTheHighestUse() {
        assertThat(build(16 * G, 5 * G)).isEqualTo(7 * G);
    }

    @Test
    void booking_roundsUp() {
        assertThat(build(16 * G, 5 * G + 1)).isEqualTo(7 * G + 2);
    }

    @Test
    void booking_isAtLeastTwoGiB() {
        assertThat(build(16 * G, G / 4)).isEqualTo(2 * G);
    }

    @Test
    void booking_isNeverAboveWhatWasAsked() {
        assertThat(build(8 * G, 7 * G)).isEqualTo(8 * G);
        assertThat(build(G, G / 4)).isEqualTo(G);
    }

    @Test
    void asked_isMemOrElseTheDefaultOfTheKind() {
        assertThat(spec("build", Option.some(12), List.of(), List.of()).asked()).isEqualTo(12 * G);
        assertThat(spec("build", Option.none(), List.of(), List.of()).asked()).isEqualTo(4 * G);
        assertThat(spec("exec", Option.none(), List.of(), List.of()).asked()).isEqualTo(G);
    }

    @Test
    void noHistory_mutationAndFilteredBuildsWithoutIts_bookFourGiBAtMost() {
        assertThat(LearnedBooking.booking(16 * G, JobKind.MUTATE, false, NONE)).isEqualTo(4 * G);
        assertThat(LearnedBooking.booking(16 * G, JobKind.BUILD, true, NONE)).isEqualTo(4 * G);
        assertThat(LearnedBooking.booking(3 * G, JobKind.BUILD, true, NONE)).isEqualTo(3 * G);
    }

    @Test
    void noHistory_everythingElseBooksAsked() {
        assertThat(LearnedBooking.booking(16 * G, JobKind.BUILD, false, NONE)).isEqualTo(16 * G);
        assertThat(LearnedBooking.filtered(spec("build", Option.none(), List.of("ATest"), List.of()))).isTrue();
        assertThat(LearnedBooking.filtered(spec("build", Option.none(), List.of("ATest"), List.of("BIT")))).isFalse();
        assertThat(LearnedBooking.filtered(spec("build", Option.none(), List.of(), List.of("BIT")))).isFalse();
    }

    @Test
    void execAndScript_alwaysBookAsked() {
        assertThat(LearnedBooking.booking(16 * G, JobKind.EXEC, false, Past.past(Option.some(G), Option.none()))).isEqualTo(16 * G);
        assertThat(LearnedBooking.booking(16 * G, JobKind.SCRIPT, false, Past.past(Option.some(G), Option.none()))).isEqualTo(16 * G);
    }

    @Test
    void use_isThePinnedPeak() {
        assertThat(LearnedBooking.use(Verdict.Passed.passed(), Option.some(3 * G), Option.some(0L), 8 * G))
            .isEqualTo(Option.some(3 * G));
    }

    @Test
    void use_ofARunThatHitItsOwnLimit_isTheLimitWhenThatIsHigher() {
        var oom = Verdict.Failed.failed(FailureKind.OOM);

        assertThat(LearnedBooking.use(oom, Option.some(3 * G), Option.none(), 4 * G)).isEqualTo(Option.some(4 * G));
        assertThat(LearnedBooking.use(oom, Option.none(), Option.none(), 4 * G)).isEqualTo(Option.some(4 * G));
        assertThat(LearnedBooking.use(Verdict.Passed.passed(), Option.some(3 * G), Option.some(1L), 4 * G))
            .isEqualTo(Option.some(4 * G));
        assertThat(LearnedBooking.use(oom, Option.some(5 * G), Option.none(), 4 * G)).isEqualTo(Option.some(5 * G));
    }

    @Test
    void use_ofALostCancelledOrRefusedRun_isNoEvidence() {
        var pinned = Option.some(3 * G);

        for (var verdict : List.<Verdict> of(Verdict.Lost.lost(LostReason.values()[0]),
                                            Verdict.Cancelled.cancelled(),
                                            Verdict.Refused.refused(RefusalReason.values()[0]))) {
            assertThat(LearnedBooking.use(verdict, pinned, Option.some(1L), 4 * G)).isEqualTo(Option.none());
        }
    }

    @Test
    void use_withoutAPinnedPeakOrAnOwnKill_isNoEvidence() {
        assertThat(LearnedBooking.use(Verdict.Passed.passed(), Option.none(), Option.some(0L), 4 * G)).isEqualTo(Option.none());
    }

    /// A run killed at the current booking raises the next one, up to what was asked.
    @Test
    void anOwnLimitRun_raisesTheNextBooking() {
        var random = new Random(576);

        for (var round = 0; round < 2_000; round++) {
            var asked = (1 + random.nextInt(32)) * G;
            var past = Past.past(Option.some((1 + random.nextInt(40)) * G / 2), Option.none());
            var before = LearnedBooking.booking(asked, JobKind.BUILD, false, past);
            var killed = LearnedBooking.use(Verdict.Failed.failed(FailureKind.OOM), Option.none(), Option.none(), before);

            assertThat(LearnedBooking.booking(asked, JobKind.BUILD, false, Past.past(past.completed(), killed)))
                .isEqualTo(Math.min(asked, Math.max(2 * G, Math.ceilDiv(before * 14, 10))));
        }
    }

    @Test
    void anIncompleteRun_asTheOnlyHistory_booksNoLessThanNoHistory() {
        var small = Past.past(Option.none(), Option.some(G / 2));

        assertThat(LearnedBooking.booking(16 * G, JobKind.BUILD, false, small)).isEqualTo(16 * G);
        assertThat(LearnedBooking.booking(16 * G, JobKind.BUILD, true, small)).isEqualTo(4 * G);
        assertThat(LearnedBooking.booking(16 * G, JobKind.MUTATE, false, small)).isEqualTo(4 * G);
    }

    @Test
    void anIncompleteRun_raisesABooking_andNeverLowersIt() {
        assertThat(LearnedBooking.booking(16 * G, JobKind.BUILD, false, Past.past(Option.some(5 * G), Option.some(G)))).isEqualTo(7 * G);
        assertThat(LearnedBooking.booking(16 * G, JobKind.BUILD, false, Past.past(Option.some(5 * G), Option.some(10 * G)))).isEqualTo(14 * G);
        assertThat(LearnedBooking.booking(16 * G, JobKind.MUTATE, false, Past.past(Option.none(), Option.some(5 * G)))).isEqualTo(7 * G);
    }

    @Test
    void aBuild_isCompleteOnlyWhenItPassed() {
        var build = spec("build", Option.none(), List.of(), List.of());
        var record = record(Option.none(), Option.none());

        assertThat(LearnedBooking.completed(build, record, Verdict.Passed.passed())).isTrue();
        assertThat(LearnedBooking.completed(build, record, Verdict.Empty.empty())).isFalse();

        for (var kind : FailureKind.values()) {
            assertThat(LearnedBooking.completed(build, record, Verdict.Failed.failed(kind))).as(kind.text()).isFalse();
        }
    }

    /// A survivor ends the run non-zero (`FAILED(rc)`), yet every mutant ran.
    @Test
    void aMutationRun_isCompleteWhenEveryMutantHasAVerdict() {
        var mutate = spec("mutate", Option.none(), List.of(), List.of());
        var red = Verdict.Failed.failed(FailureKind.RC);

        assertThat(LearnedBooking.completed(mutate, rows(Map.of("m1", MutantOutcome.SURVIVED, "m2", MutantOutcome.RED)), red)).isTrue();
        assertThat(LearnedBooking.completed(mutate, rows(Map.of("m1", MutantOutcome.SURVIVED)), red)).as("m2 did not run").isFalse();
        assertThat(LearnedBooking.completed(mutate, record(Option.none(), Option.none()), red)).as("no block").isFalse();
    }

    @Test
    void aRunThatHitItsOwnLimit_isNeverComplete() {
        var all = Option.some(MutateBlock.mutateBlock(Map.of("m1", MutantOutcome.RED, "m2", MutantOutcome.RED)));

        assertThat(LearnedBooking.completed(spec("mutate", Option.none(), List.of(), List.of()), record(all, Option.some(1L)), Verdict.Passed.passed()))
            .isFalse();
        assertThat(LearnedBooking.completed(spec("build", Option.none(), List.of(), List.of()), record(Option.none(), Option.some(1L)), Verdict.Passed.passed()))
            .isFalse();
    }

    @Test
    void aReadingOfZero_isNoReading() {
        assertThat(LearnedBooking.use(Verdict.Passed.passed(), Option.some(0L), Option.some(0L), 4 * G)).isEqualTo(Option.none());
        assertThat(LearnedBooking.use(Verdict.Failed.failed(FailureKind.OOM), Option.some(0L), Option.none(), 4 * G)).isEqualTo(Option.some(4 * G));
    }

    private static TicketRecord rows(Map<String, MutantOutcome> rows) {
        return record(Option.some(MutateBlock.mutateBlock(rows)), Option.some(0L));
    }

    private static TicketRecord record(Option<MutateBlock> mutate, Option<Long> ownKills) {
        return TicketRecord.ticketRecord(id("t00000000001"), Option.none(), "h1", 1, "v1", at(0), Option.some(at(1)), Option.some(at(2)), Option.some(at(3)),
                                         Option.none(), Exit.Exited.exited(0), Option.some(0), false, WindowKills.NONE, WindowDeltas.quiet(), Counts.none(),
                                         ManifestResult.unspecified(), Summary.empty(), mutate, Option.none(), Option.none(), Option.none(), Option.none(),
                                         Option.none(), Option.none(), Option.none(), ownKills)
                           .unwrap();
    }

    private static Spec spec(String kind, Option<Integer> memGiB, List<String> tests, List<String> its) {
        return Spec.parse(RawSpec.rawSpec("pragmaticalabs/temper",
                                          SHA,
                                          kind,
                                          List.of("verify"),
                                          tests,
                                          its,
                                          memGiB,
                                          1,
                                          false,
                                          kind.equals("mutate") ? List.of("m1", "m2") : List.of(),
                                          false,
                                          "host",
                                          Option.none()),
                          64 * GIB)
                   .unwrap();
    }
}
