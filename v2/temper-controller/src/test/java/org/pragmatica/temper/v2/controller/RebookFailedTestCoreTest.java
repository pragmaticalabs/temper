package org.pragmatica.temper.v2.controller;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.Counts.PluginCount;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.record.ManifestResult;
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

/// #553: a run whose record counts a failed testcase is never re-booked and never `exhausted`, whatever re-bookable cause it sealed with; the same record
/// with no failed testcase re-books as before. The rows are every cause whose `rebook()` is not `NO`, so a cause made re-bookable later needs a record here.
class RebookFailedTestCoreTest {
    private static final PluginCount GREEN = PluginCount.pluginCount(3, 0);
    private static final PluginCount ONE_FAILED = PluginCount.pluginCount(3, 1);

    static Stream<TicketCause> rebookable() {
        return Stream.of(TicketCause.values()).filter(cause -> cause.rebook() != Rebook.NO);
    }

    private static TicketRecord sealedAs(TicketCause cause, Counts counts) {
        return switch (cause) {
            case DISK -> record(Exit.Exited.exited(1), Option.some(1), Option.some(0L), Option.none(), counts);
            case DEPS_TRANSFER -> record(Exit.Exited.exited(1), Option.some(1), Option.none(), Option.some("deps-transfer; Could not transfer artifact"), counts);
            case DOCKER_RESTART -> record(Exit.Lost.lost(LostReason.DOCKER_RESTART), Option.none(), Option.none(), Option.none(), counts);
            case NO_OUTPUT -> record(Exit.Exited.exited(10), Option.some(10), Option.none(), Option.some("no-output"), counts);
            case OOM -> record(Exit.Lost.lost(LostReason.QUEUE_OOM), Option.none(), Option.none(), Option.none(), counts);
            case ORPHANED -> record(Exit.Lost.lost(LostReason.UNIT_VANISHED), Option.none(), Option.none(), Option.none(), counts);
            default -> throw new IllegalStateException("No record sealed as " + cause + ": add its row");
        };
    }

    private static TicketRecord record(Exit exit, Option<Integer> rc, Option<Long> diskFreeEnd, Option<String> cause, Counts counts) {
        return record(exit, rc, diskFreeEnd, WindowKills.NONE, cause, counts);
    }

    private static TicketRecord record(Exit exit, Option<Integer> rc, Option<Long> diskFreeEnd, WindowKills kills, Option<String> cause, Counts counts) {
        return record(exit, rc, diskFreeEnd, kills, cause, counts, false);
    }

    private static TicketRecord record(Exit exit, Option<Integer> rc, Option<Long> diskFreeEnd, WindowKills kills, Option<String> cause, Counts counts, boolean cancelled) {
        return TicketRecord.ticketRecord(id("t00000000001"), Option.none(), "h1", 1, "v1", at(0), Option.some(at(1)), Option.some(at(2)), Option.some(at(3)),
                                         diskFreeEnd, exit, rc, cancelled, kills, WindowDeltas.quiet(), counts, ManifestResult.unspecified(),
                                         Summary.empty(), Option.none(), Option.none(), Option.none(), cause, Option.none(), Option.none(), Option.none(),
                                         Option.none(), Option.none())
                           .unwrap();
    }

    private static Ticket original() {
        return waiting("t00000000001", 0, 2);
    }

    private static Ticket rebook() {
        var spec = submission("t00000000001", 0, 2, 0, 3600);
        var link = RebookLink.rebookLink(id("original0001"), Option.some(host("h1")), false, false);

        return Ticket.waiting(Submission.submission(spec.id(), spec.spec(), 0, spec.submittedAt(), spec.deadline(), 2, Option.none(), spec.source(), Option.none(), Option.some(link)));
    }

    private static boolean replaced(TicketCause cause, Counts counts) {
        var seal = Rebooks.causeOf(original(), sealedAs(cause, counts)).unwrap();

        return Rebooks.replacing(original(), seal, Option.some(host("h1")), at(4)).isPresent();
    }

    private static boolean exhausted(TicketCause cause, Counts counts) {
        return Rebooks.exhausted(rebook(), Rebooks.causeOf(rebook(), sealedAs(cause, counts)).unwrap());
    }

    @ParameterizedTest
    @MethodSource("rebookable")
    void aFailedTest_isNeverRebooked_inEitherPlugin(TicketCause cause) {
        assertThat(replaced(cause, Counts.counts(ONE_FAILED, GREEN))).as("surefire").isFalse();
        assertThat(replaced(cause, Counts.counts(GREEN, ONE_FAILED))).as("failsafe").isFalse();
    }

    @ParameterizedTest
    @MethodSource("rebookable")
    void aRebookThatFailsATest_isNotExhausted(TicketCause cause) {
        assertThat(exhausted(cause, Counts.counts(ONE_FAILED, GREEN))).isFalse();
    }

    private static final long LOW = 0L;

    private static Ticket script(Ticket ticket) {
        var from = ticket.submission();
        var spec = Spec.parse(RawSpec.rawSpec("pragmaticalabs/temper", from.spec().sha(), "script", List.of("ops/check.sh"), List.of(), List.of(), Option.some(1), 1, false, List.of(), false, "host", Option.some(600)),
                              64L << 30)
                       .unwrap();

        return Ticket.waiting(Submission.submission(from.id(), spec, from.priority(), from.submittedAt(), from.deadline(), from.budget(), from.pin(), from.source(), from.dedupKey(), from.rebook()));
    }

    private static boolean rebooked(Ticket ticket, TicketRecord record) {
        return Rebooks.replacing(ticket, Rebooks.causeOf(ticket, record).unwrap(), Option.some(host("h1")), at(4)).isPresent();
    }

    private static TicketRecord exitedOne(Option<String> cause) {
        return record(Exit.Exited.exited(1), Option.some(1), Option.some(LOW), cause, Counts.none());
    }

    /// #550: a script has no testcases; its exit is its whole result, so a red one on a full disk stands as a failed test does.
    @Test
    void aScriptThatStartedAndExitedNonZero_isNeverRebooked_norExhausted_andKeepsItsCause() {
        var seal = Rebooks.causeOf(script(original()), exitedOne(Option.none())).unwrap();

        assertThat(seal.cause()).isEqualTo(TicketCause.DISK);
        assertThat(rebooked(script(original()), exitedOne(Option.none()))).isFalse();
        assertThat(Rebooks.exhausted(script(rebook()), Rebooks.causeOf(script(rebook()), exitedOne(Option.none())).unwrap())).isFalse();
        assertThat(rebooked(original(), exitedOne(Option.none()))).as("control: a build with the same record").isTrue();
    }

    /// The agent puts the script's own exit in the cause when it could not read the window's end; that names no reason the script did not run.
    @Test
    void aScriptsOwnExit_isNeverRebooked_whenTheWindowsEndWasUnreadable() {
        var red = exitedOne(Option.some("job exited rc 1; window unreadable: no copy"));
        var unstarted = exitedOne(Option.some("script-not-started; window unreadable: no copy"));

        assertThat(Rebooks.causeOf(script(original()), red).unwrap().cause()).isEqualTo(TicketCause.DISK);
        assertThat(rebooked(script(original()), red)).isFalse();
        assertThat(rebooked(script(original()), unstarted)).as("control: it never started").isTrue();
        assertThat(rebooked(original(), red)).as("control: a build with the same record").isTrue();
    }

    /// C-T552-R2: the verdict stays LOST(docker-restart), and the exit is still the script's own result, so no green re-book may stand for it.
    @Test
    void aScriptThatExitedNonZeroWhileDockerRestarted_isNotRebooked() {
        var red = record(Exit.Exited.exited(1), Option.some(1), Option.none(), WindowKills.DOCKER_RESTART, Option.none(), Counts.none());
        var lost = record(Exit.Lost.lost(LostReason.DOCKER_RESTART), Option.none(), Option.none(), Option.none(), Counts.none());

        assertThat(Rebooks.causeOf(script(original()), red).unwrap().cause()).isEqualTo(TicketCause.DOCKER_RESTART);
        assertThat(rebooked(script(original()), red)).isFalse();
        assertThat(rebooked(script(original()), lost)).as("control: the script itself was lost").isTrue();
        assertThat(rebooked(original(), red)).as("control: a build with the same record").isTrue();
    }

    @Test
    void aScriptThatNeverStarted_orWasLost_rebooksAndExhaustsAsBefore() {
        var unstarted = exitedOne(Option.some("script-not-started"));
        var lost = sealedAs(TicketCause.ORPHANED, Counts.none());

        assertThat(rebooked(script(original()), unstarted)).isTrue();
        assertThat(rebooked(script(original()), lost)).isTrue();
        assertThat(Rebooks.exhausted(script(rebook()), Rebooks.causeOf(script(rebook()), unstarted).unwrap())).isTrue();
        assertThat(Rebooks.exhausted(script(rebook()), Rebooks.causeOf(script(rebook()), lost).unwrap())).isTrue();
    }

    @ParameterizedTest
    @MethodSource("rebookable")
    void noFailedTest_rebooksAndExhaustsAsBefore(TicketCause cause) {
        assertThat(replaced(cause, Counts.counts(GREEN, GREEN))).isTrue();
        assertThat(exhausted(cause, Counts.counts(GREEN, GREEN))).isTrue();
    }

    /// #563, conditions 1 and 4: the lane asked for the end, so no cause re-books the ticket or marks a re-book exhausted; the same record without the cancel does both.
    @ParameterizedTest
    @MethodSource("rebookable")
    void aCancelledRun_isNeverRebooked_norExhausted_whateverItsCause(TicketCause cause) {
        var plain = sealedAs(cause, Counts.none());
        var cancelled = record(plain.exit(), plain.rc(), plain.diskFreeEnd(), plain.window(), plain.cause(), plain.counts(), true);

        assertThat(rebooked(original(), cancelled)).isFalse();
        assertThat(Rebooks.exhausted(rebook(), Rebooks.causeOf(rebook(), cancelled).unwrap())).isFalse();
        assertThat(rebooked(original(), plain)).as("control: nobody cancelled it").isTrue();
        assertThat(Rebooks.exhausted(rebook(), Rebooks.causeOf(rebook(), plain).unwrap())).as("control: nobody cancelled the re-book").isTrue();
    }
}
