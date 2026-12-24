package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// temper#604: two jobs that run the integration tests of one module with fixed ports never share a host.
/// Breaking inputs: two in one poll, one running, one offered, the other ways to select the module, a neighbour that only compiles it, a job behind the passed-over one.
class FixedPortsCoreTest {
    private static final String FORGE = "-f aether/forge/forge-tests/pom.xml -Pwith-e2e verify";
    private static final String NODE = "-pl aether/node -am verify";

    private static Spec build(String repo, String args) {
        return Spec.parse(RawSpec.rawSpec(repo, SHA, "build", List.of(args.split(" ")), List.of(), List.of(), Option.none(), 1, false, List.of(), false, "host",
                                          Option.some(600)),
                          64 * GIB)
                   .unwrap();
    }

    private static Ticket row(String id, String args, long budget, int priority, TicketState state) {
        return Ticket.ticket(submission(id, build("pragmaticalabs/pragmatica", args), priority, budget, 0, 86_400, Option.none()), 1, state);
    }

    private static Ticket queued(String id, String args) {
        return row(id, args, 10, 0, Waiting.waiting());
    }

    private static Ticket job(String host, String args) {
        return row("job000000001", args, 10, 0, Running.running(host(host), 1, false, Option.some(at(0))));
    }

    private static Admission walk(long free, Ticket... rows) {
        return Admission.offers(List.of(rows), Fleet.fleet(List.of(active("h1", 100, 1, 0, 100, free))), host("h1"), clock(0, 10));
    }

    private static List<String> offered(long free, Ticket... rows) {
        return walk(free, rows).offers().stream().map(offer -> offer.id().text()).toList();
    }

    @Test
    void ofTwoWaitingInOnePoll_oneIsOffered_andAnotherJobBesideIt() {
        assertThat(offered(100, queued("forge0000001", FORGE), queued("forge0000002", FORGE), queued("node00000001", NODE)))
            .containsExactly("forge0000001", "node00000001");
    }

    @Test
    void besideARunningOne_theSecondWaits_andStartsWhenItIsGone() {
        assertThat(offered(90, job("h1", FORGE), queued("forge0000002", FORGE))).isEmpty();
        assertThat(offered(100, queued("forge0000002", FORGE))).containsExactly("forge0000002");
    }

    @Test
    void besideAnOpenOffer_theSecondWaits() {
        var open = row("open00000000", FORGE, 10, 0, Offered.offered(host("h1"), 1, 1, at(5)));

        assertThat(offered(100, open, queued("forge0000002", FORGE))).isEmpty();
    }

    @Test
    void thePassedOverTicket_takesNoReservation_soAJobBehindItStarts() {
        var wide = row("forge0000002", FORGE, 60, 5, Waiting.waiting());
        var walk = walk(50, job("h1", FORGE), wide, queued("node00000001", NODE));

        assertThat(walk.reservation()).isEqualTo(Option.none());
        assertThat(walk.offers()).extracting(offer -> offer.id().text()).containsExactly("node00000001");
    }

    @ParameterizedTest
    @ValueSource(strings = {"-Pwith-e2e -pl aether/forge/forge-tests -am verify", "-Pwith-e2e -pl aether/node,aether/forge/forge-tests install", "-Pwith-e2e -pl :forge-tests verify",
                            "-f ./aether/forge/forge-tests verify", "-Pwith-e2e -fae verify", "-f aether/forge/pom.xml -Pwith-e2e verify",
                            "-Pwith-e2e -pl aether/forge/forge-core -amd verify"})
    void everyWayToRunTheModule_isSeen(String args) {
        assertThat(offered(90, job("h1", FORGE), queued("other0000001", args))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"-Pwith-e2e -pl aether/forge/forge-tests -am test-compile", "-Pwith-e2e -pl aether/forge/forge-tests -am test", "-pl aether/forge/forge-core -am verify", "verify",
                            "-Pwith-e2e -pl aether/node -am verify", "-f aether/node/pom.xml -Pwith-e2e verify"})
    void aJobThatDoesNotRunItsTests_startsBesideOne(String args) {
        assertThat(offered(90, job("h1", FORGE), queued("other0000001", args))).containsExactly("other0000001");
    }

    @Test
    void theSamePathInAnotherRepository_isNoClash() {
        var other = Ticket.ticket(submission("other0000001", build("pragmaticalabs/temper", FORGE), 0, 10, 0, 86_400, Option.none()), 1, Waiting.waiting());

        assertThat(offered(90, job("h1", FORGE), other)).containsExactly("other0000001");
    }

    @Test
    void withTwoHosts_bothRun_andOnePinnedToTheHostOfTheOther_waits() {
        var fleet = Fleet.fleet(List.of(active("h1", 100, 1, 0, 100, 90), active("h2", 100, 1, 0, 100, 100)));
        var pinned = Ticket.ticket(submission("pinned000001", build("pragmaticalabs/pragmatica", FORGE), 5, 10, 0, 86_400, Option.some(host("h1"))), 1, Waiting.waiting());
        var free = queued("forge0000002", FORGE);

        assertThat(Admission.offers(List.of(job("h1", FORGE), pinned, free), fleet, host("h1"), clock(0, 10)).offers()).isEmpty();
        assertThat(Admission.offers(List.of(pinned, free), fleet, host("h2"), clock(0, 10)).offers()).extracting(offer -> offer.id().text())
                                                                                                     .containsExactly("forge0000002");
    }
}
