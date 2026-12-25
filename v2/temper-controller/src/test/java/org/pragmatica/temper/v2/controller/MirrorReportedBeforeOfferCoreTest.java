package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.ControllerError.BudgetExceedsFleet;
import org.pragmatica.temper.v2.controller.ControllerError.HostLacksRepository;
import org.pragmatica.temper.v2.controller.ControllerError.NoHostHoldsRepository;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// #565: a job is offered only to a host whose agent holds a mirror of its repository, and a submit no host could ever build is refused. The breaking inputs are the
/// two ways to be wrong: a host with no list treated as one with an empty list (the whole fleet refuses), and a check that does not ask the rule (a job waits for ever).
class MirrorReportedBeforeOfferCoreTest {
    private static final String TEMPER = "pragmaticalabs/temper";
    private static final String OTHER = "pragmaticalabs/other";
    private static final String JOB = "t00000000001";

    private static Host naming(Host host, String... mirrors) {
        return Host.host(host.name(), host.state(), host.hNominal(), host.epoch(), host.lastPoll(), host.tunnel(),
                         host.report().map(last -> last.withMirrors(Option.some(List.of(mirrors)))));
    }

    private static Host h1() {
        return running(active("h1", 10, 1, 0), "v1");
    }

    private static Host h2() {
        return running(active("h2", 10, 1, 0), "v1");
    }

    private static List<String> offered(Ticket ticket, Host polling, Host... fleet) {
        return Admission.offers(List.of(ticket), Fleet.fleet(List.of(fleet)), polling.name(), clock(0, 10))
                        .offers()
                        .stream()
                        .map(offer -> offer.id().text())
                        .toList();
    }

    private static Submission submitted(Option<HostName> pin) {
        return submission(JOB, spec(1, false), 0, 1, 0, 3600, pin);
    }

    private static Ticket refusedAtH1(Submission submission) {
        return Ticket.waiting(submission).offeredTo(host("h1"), 1, at(0)).refusedBy(host("h1"), 1, "run-deadline-over-max", "v1", at(1));
    }

    @Nested
    class Stored {
        private final Statement statement = Statement.statement(List.of(), List.of(), List.of(), List.of(), List.of());

        @Test
        void aPollsMirrors_areKeptByTheReport_andByEveryCopyOfIt() {
            var named = h1().reported(emptyPoll(1, 10, 10).withMirrors(List.of(TEMPER)), statement, at(5));
            var copied = named.reserved(id("head00000000"), at(6)).unreserved(at(7)).report().map(last -> last.withAgentVersion("v2").withKinds(Option.none()).withIdleSince(Option.none()));

            assertThat(named.report().flatMap(Report::mirrors)).isEqualTo(Option.some(List.of(TEMPER)));
            assertThat(copied.flatMap(Report::mirrors)).isEqualTo(Option.some(List.of(TEMPER)));
        }

        @Test
        void aPollWithNoList_afterOneWithAList_leavesNone() {
            var silent = naming(h1(), OTHER).reported(emptyPoll(1, 10, 10), statement, at(5));

            assertThat(silent.report().flatMap(Report::mirrors)).isEqualTo(Option.none());
            assertThat(silent.holds(TEMPER)).isTrue();
        }
    }

    @Nested
    class Placement {
        @Test
        void aHostWithoutTheMirror_isNotOfferedTheJob_andTheOneWithItIs() {
            var without = naming(h1(), OTHER);
            var with = naming(h2(), OTHER, TEMPER);

            assertThat(offered(waiting(JOB, 0, 1), without, without, with)).isEmpty();
            assertThat(offered(waiting(JOB, 0, 1), with, without, with)).containsExactly(JOB);
        }

        @Test
        void anEmptyList_isNoMirror_andNoListIsAsBefore() {
            assertThat(offered(waiting(JOB, 0, 1), naming(h1()), naming(h1()))).isEmpty();
            assertThat(offered(waiting(JOB, 0, 1), h1(), h1())).containsExactly(JOB);
        }

        @Test
        void theMirror_isComparedWithoutCase() {
            assertThat(offered(waiting(JOB, 0, 1), naming(h1(), "PragmaticaLabs/Temper"), naming(h1(), "PragmaticaLabs/Temper"))).containsExactly(JOB);
        }

        @Test
        void aRebookedJob_staysOffTheHostWithTheSameGap_andGoesBackToTheOnlyHostWithTheMirror() {
            var first = submitted(Option.none());
            var again = Ticket.waiting(Submission.submission(first.id(), first.spec(), 0, first.submittedAt(), first.deadline(), 1, Option.none(), "source", Option.none(),
                                                             Option.some(RebookLink.rebookLink(id("t00000000000"), Option.some(host("h1")), false, false))));
            var ran = naming(h1(), TEMPER);
            var gap = naming(h2(), OTHER);

            assertThat(offered(again, gap, ran, gap)).isEmpty();
            assertThat(offered(again, ran, ran, gap)).as("the host it avoids is the only one that can build it").containsExactly(JOB);
        }

        @Test
        void aRefusalAtEveryHostWithTheMirror_seals_thoughAHostWithoutItNeverRefused() {
            var fleet = Fleet.fleet(List.of(naming(h1(), TEMPER), naming(h2(), OTHER)));

            assertThat(refusedAtH1(submitted(Option.none())).sealedWhenRefusedByAll(fleet, at(5)).state()).isInstanceOf(Sealed.class);
        }

        @Test
        void aMirrorThatArrivesWithThisPoll_isReadBeforeTheSealDecision() {
            var arriving = naming(h2(), OTHER);
            var fleet = Fleet.fleet(List.of(naming(h1(), TEMPER), arriving));
            var round = PollRound.round(arriving, emptyPoll(1, 10, 10).withMirrors(List.of(TEMPER)), List.of(refusedAtH1(submitted(Option.none()))), fleet, clock(0, 5));

            assertThat(((PollRound.Answered) round).admission().offers()).hasSize(1);
        }

        @Test
        void aMirrorThatLeavesWithThisPoll_isNoLongerOffered() {
            var leaving = naming(h1(), TEMPER);
            var round = PollRound.round(leaving, emptyPoll(1, 10, 10).withMirrors(List.of()), List.of(waiting(JOB, 0, 1)), Fleet.fleet(List.of(leaving)), clock(0, 5));

            assertThat(((PollRound.Answered) round).admission().offers()).isEmpty();
        }

        /// The same race for `kinds` (#550): the seal decision read the kinds of the poll before.
        @Test
        void aKindThatArrivesWithThisPoll_isReadBeforeTheSealDecision() {
            var script = Spec.parse(RawSpec.rawSpec(TEMPER, SHA, "script", List.of("ops/check.sh"), List.of(), List.of(), Option.some(1), 1, false, List.of(), false,
                                                    "host", Option.some(600)), 64L << 30).unwrap();
            var refused = refusedAtH1(submission(JOB, script, 0, 1, 0, 3600, Option.none()));
            var runsIt = Host.host(host("h1"), HostState.ACTIVE, 10, Option.some(1L), Option.some(at(0)), Option.none(),
                                   h1().report().map(last -> last.withKinds(Option.some(List.of("script")))));
            var round = PollRound.round(h2(), emptyPoll(1, 10, 10).withKinds(List.of(JobKind.values())), List.of(refused), Fleet.fleet(List.of(runsIt, h2())), clock(0, 5));

            assertThat(((PollRound.Answered) round).admission().offers()).hasSize(1);
        }
    }

    @Nested
    class Alarmed {
        private static final long LONG_AFTER = 1300;

        private static List<String> alarms(Host host) {
            var idle = host;

            for (long second = 0; second <= LONG_AFTER; second += 30) {
                idle = idle.reported(emptyPoll(1, 10, 10).withMirrors(host.report().flatMap(Report::mirrors).or(List.of())),
                                     Statement.statement(List.of(), List.of(), List.of(), List.of(), List.of()), at(second));
            }
            return Alarms.list(List.of(waiting(JOB, 0, 1)), Fleet.fleet(List.of(idle)), Option.none(), List.of(), clock(0, LONG_AFTER)).stream().map(Alarm::text).toList();
        }

        @Test
        void hostIdle_isNotRaisedForAJobTheHostHasNoMirrorFor() {
            assertThat(alarms(naming(h1(), TEMPER))).contains("host-idle(h1)");
            assertThat(alarms(naming(h1(), OTHER))).noneMatch(text -> text.startsWith("host-idle") || text.startsWith("slot-unfilled"));
        }

        @Test
        void aJobWhoseMirrorIsGone_isNotReportedAsOneThatNeedsMoreMemory() {
            assertThat(alarms(naming(h1(), OTHER))).noneMatch(text -> text.startsWith("budget-exceeds-fleet"));
        }

        private static List<String> missing(Ticket ticket, Host... fleet) {
            return Alarms.list(List.of(ticket), Fleet.fleet(List.of(fleet)), Option.none(), List.of(), clock(0, 5))
                         .stream()
                         .map(Alarm::text)
                         .filter(text -> text.startsWith("no-host"))
                         .toList();
        }

        @Test
        void aWaitingJobWhoseMirrorLeftEveryActiveHost_isNamedWithItsRepository() {
            assertThat(missing(waiting(JOB, 0, 1), naming(h1(), OTHER), naming(h2()))).containsExactly("no-host-holds-repository(t00000000001: pragmaticalabs/temper)");
            assertThat(missing(waiting(JOB, 0, 1), naming(h1(), OTHER), inState(naming(h2(), TEMPER), HostState.DRAINING)))
                .as("a drained host starts nothing").containsExactly("no-host-holds-repository(t00000000001: pragmaticalabs/temper)");
        }

        @Test
        void aRepositoryOneActiveHostHolds_orMayHold_raisesNothing() {
            assertThat(missing(waiting(JOB, 0, 1), naming(h1(), OTHER), naming(h2(), "PragmaticaLabs/Temper"))).isEmpty();
            assertThat(missing(waiting(JOB, 0, 1), naming(h1(), OTHER), h2())).as("an agent that names no mirrors").isEmpty();
        }

        @Test
        void aPinnedJob_asksItsOwnHostOnly() {
            var pinned = Ticket.waiting(submitted(Option.some(host("h1"))));

            assertThat(missing(pinned, naming(h1(), OTHER), naming(h2(), TEMPER))).containsExactly("no-host-holds-repository(t00000000001: pragmaticalabs/temper)");
            assertThat(missing(pinned, naming(h1(), TEMPER), naming(h2(), OTHER))).isEmpty();
        }

        @Test
        void withNoActiveHost_theRepositoryIsNotWhatTheJobWaitsFor() {
            assertThat(missing(waiting(JOB, 0, 1), inState(naming(h1(), OTHER), HostState.DRAINING))).isEmpty();
        }

        @Test
        void aJobThatIsNotWaiting_raisesNothing() {
            assertThat(missing(waiting(JOB, 0, 1).offeredTo(host("h1"), 1, at(0)), naming(h1(), OTHER))).isEmpty();
        }

        /// The mirror is on a host that does not run the kind: no host can start the job, and the budget alarm would not say why.
        @Test
        void aScriptWhoseRepositoryIsOnlyOnAHostThatRunsNoScripts_isNamed() {
            var script = Spec.parse(RawSpec.rawSpec(TEMPER, SHA, "script", List.of("ops/check.sh"), List.of(), List.of(), Option.some(1), 1, false, List.of(), false,
                                                    "host", Option.some(600)), 64L << 30).unwrap();
            var runsIt = Host.host(host("h1"), HostState.ACTIVE, 10, Option.some(1L), Option.some(at(0)), Option.none(),
                                   naming(h1(), OTHER).report().map(last -> last.withKinds(Option.some(List.of("script")))));
            var job = Ticket.waiting(submission(JOB, script, 0, 1, 0, 3600, Option.none()));

            assertThat(missing(job, runsIt, naming(h2(), TEMPER))).containsExactly("no-host-holds-repository(t00000000001: pragmaticalabs/temper)");
            assertThat(missing(job, naming(h2(), OTHER))).as("the kind is what it waits for").containsExactly("no-host-runs-kind(t00000000001: script)");
        }

        @Test
        void aJobTooBigForTheOnlyHostWithTheMirror_exceedsTheFleet() {
            var small = naming(active("h1", 5, 1, 0), TEMPER);
            var big = naming(active("h2", 10, 1, 0), OTHER);

            assertThat(Admission.exceedsFleet(waiting(JOB, 0, 8), Fleet.fleet(List.of(small, big)))).isTrue();
            assertThat(Admission.exceedsFleet(waiting(JOB, 0, 5), Fleet.fleet(List.of(small, big)))).isFalse();
        }
    }

    @Nested
    class Submit {
        private static boolean accepted(Host... hosts) {
            return Admission.admissible(submitted(Option.none()), Fleet.fleet(List.of(hosts))).isSuccess();
        }

        @Test
        void whenEveryHostReportsAListWithoutTheRepository_isRefused_namingTheOnesThatCanBeBuilt() {
            var refused = failureOf(Admission.admissible(submitted(Option.none()), Fleet.fleet(List.of(naming(h1(), "siy/z", OTHER), naming(h2(), "PragmaticaLabs/Other", "a/a")))));

            assertThat(refused).isInstanceOf(NoHostHoldsRepository.class);
            assertThat(refused.message()).isEqualTo("No build host has a mirror of pragmaticalabs/temper; repositories that can be built: a/a, PragmaticaLabs/Other, siy/z");
        }

        @Test
        void whenEveryListIsEmpty_isRefused_andTheTextSaysNone() {
            assertThat(failureOf(Admission.admissible(submitted(Option.none()), Fleet.fleet(List.of(naming(h1()))))).message()).endsWith("repositories that can be built: none");
        }

        @Test
        void oneHostWithoutAList_accepts() {
            assertThat(accepted(naming(h1(), OTHER), h2())).isTrue();
        }

        @Test
        void aRetiredHost_countsForNothing() {
            assertThat(accepted(naming(h1(), OTHER), inState(h2(), HostState.RETIRED))).as("its missing list accepts nothing").isFalse();
            assertThat(accepted(naming(h1(), OTHER), inState(naming(h2(), TEMPER), HostState.RETIRED))).as("its mirror accepts nothing").isFalse();
        }

        @Test
        void aDrainedHost_countsWithItsLastList() {
            assertThat(accepted(naming(h1(), OTHER), inState(naming(h2(), TEMPER), HostState.DRAINING))).isTrue();
        }

        @Test
        void noHostAtAll_isRefusedAsBefore_notForTheMirror() {
            assertThat(failureOf(Admission.admissible(submitted(Option.none()), Fleet.fleet(List.of())))).isInstanceOf(BudgetExceedsFleet.class);
        }

        @Test
        void pinnedToAHostWithoutTheMirror_isRefused_thoughAnotherHostHasIt() {
            var fleet = Fleet.fleet(List.of(naming(h1(), OTHER), naming(h2(), TEMPER)));
            var refused = failureOf(Admission.admissible(submitted(Option.some(host("h1"))), fleet));

            assertThat(refused).isInstanceOf(HostLacksRepository.class);
            assertThat(refused.message()).isEqualTo("Host h1 has no mirror of pragmaticalabs/temper; repositories it can build: pragmaticalabs/other");
            assertThat(Admission.admissible(submitted(Option.some(host("h2"))), fleet).isSuccess()).isTrue();
        }
    }

    @Nested
    class Spelling {
        @Test
        void theSpecTakesTheMirrorsSpelling_theSameOneWhateverWasTyped() {
            var fleet = Fleet.fleet(List.of(naming(h1(), "pragmaticalabs/Temper"), naming(h2(), "PragmaticaLabs/temper")));
            var typed = spec(1, false);

            assertThat(fleet.spelled(typed).repo()).isEqualTo("PragmaticaLabs/temper");
            assertThat(fleet.spelled(typed.withRepo("PRAGMATICALABS/TEMPER"))).isEqualTo(fleet.spelled(typed));
        }

        @Test
        void aRepositoryNoListKnows_staysAsTyped_andARetiredHostsSpellingIsNotTaken() {
            var retired = inState(naming(h2(), "PragmaticaLabs/Temper"), HostState.RETIRED);

            assertThat(Fleet.fleet(List.of(naming(h1(), OTHER), retired)).spelled(spec(1, false))).isEqualTo(spec(1, false));
        }
    }
}
