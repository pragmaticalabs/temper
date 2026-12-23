package org.pragmatica.temper.v2.controller;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.verdict.FailureKind;
import org.pragmatica.temper.v2.protocol.verdict.LostReason;
import org.pragmatica.temper.v2.protocol.verdict.RefusalReason;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// #576, the CTO's rule, one row per sentence.
class LearnedBookingCoreTest {
    private static final long G = 1L << 30;

    private static long build(long asked, List<Long> uses) {
        return LearnedBooking.booking(asked, JobKind.BUILD, false, uses);
    }

    @Test
    void booking_isOneAndFourTenthsOfTheHighestUse() {
        assertThat(build(16 * G, List.of(3 * G, 5 * G, 4 * G))).isEqualTo(7 * G);
    }

    @Test
    void booking_roundsUp() {
        assertThat(build(16 * G, List.of(5 * G + 1))).isEqualTo(7 * G + 2);
    }

    @Test
    void booking_looksAtTheNewestTwentyRunsOnly() {
        var uses = new ArrayList<>(Collections.nCopies(20, 3 * G));
        uses.add(10 * G);

        assertThat(build(16 * G, uses)).isEqualTo(Math.ceilDiv(3 * G * 14, 10));
    }

    @Test
    void booking_isAtLeastTwoGiB() {
        assertThat(build(16 * G, List.of(G / 4))).isEqualTo(2 * G);
    }

    @Test
    void booking_isNeverAboveWhatWasAsked() {
        assertThat(build(8 * G, List.of(7 * G))).isEqualTo(8 * G);
        assertThat(build(G, List.of(G / 4))).isEqualTo(G);
    }

    @Test
    void asked_isMemOrElseTheDefaultOfTheKind() {
        assertThat(LearnedBooking.asked(spec("build", Option.some(12), List.of(), List.of()))).isEqualTo(12 * G);
        assertThat(LearnedBooking.asked(spec("build", Option.none(), List.of(), List.of()))).isEqualTo(4 * G);
        assertThat(LearnedBooking.asked(spec("exec", Option.none(), List.of(), List.of()))).isEqualTo(G);
    }

    @Test
    void noHistory_mutationAndFilteredBuildsWithoutIts_bookFourGiBAtMost() {
        assertThat(LearnedBooking.booking(16 * G, JobKind.MUTATE, false, List.of())).isEqualTo(4 * G);
        assertThat(LearnedBooking.booking(16 * G, JobKind.BUILD, true, List.of())).isEqualTo(4 * G);
        assertThat(LearnedBooking.booking(3 * G, JobKind.BUILD, true, List.of())).isEqualTo(3 * G);
    }

    @Test
    void noHistory_everythingElseBooksAsked() {
        assertThat(build(16 * G, List.of())).isEqualTo(16 * G);
        assertThat(LearnedBooking.filtered(spec("build", Option.none(), List.of("ATest"), List.of()))).isTrue();
        assertThat(LearnedBooking.filtered(spec("build", Option.none(), List.of("ATest"), List.of("BIT")))).isFalse();
        assertThat(LearnedBooking.filtered(spec("build", Option.none(), List.of(), List.of("BIT")))).isFalse();
    }

    @Test
    void execAndScript_alwaysBookAsked() {
        assertThat(LearnedBooking.booking(16 * G, JobKind.EXEC, false, List.of(G))).isEqualTo(16 * G);
        assertThat(LearnedBooking.booking(16 * G, JobKind.SCRIPT, false, List.of(G))).isEqualTo(16 * G);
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

    /// An own-limit run at the current booking is added as the newest; while it is among the 20, the booking does not fall below.
    @Test
    void anAddedOwnLimitRun_neverLowersTheBooking() {
        var random = new Random(576);

        for (var round = 0; round < 2_000; round++) {
            var asked = (1 + random.nextInt(32)) * G;
            var uses = new ArrayList<Long>();
            random.ints(random.nextInt(30), 1, 40)
                  .forEach(gib -> uses.add(gib * G / 2));
            var before = build(asked, uses);
            var oom = Verdict.Failed.failed(FailureKind.OOM);

            uses.addFirst(LearnedBooking.use(oom, Option.none(), Option.none(), before).or(0L));

            for (var later = 1; later < LearnedBooking.RUNS; later++) {
                assertThat(build(asked, uses)).isGreaterThanOrEqualTo(before);
                uses.addFirst((long) random.nextInt(8) * G);
            }
        }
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
                                          List.of(),
                                          false,
                                          "host",
                                          Option.none()),
                          64 * GIB)
                   .unwrap();
    }
}
