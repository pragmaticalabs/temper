package org.pragmatica.temper.v2.controller;

import java.util.ArrayList;
import java.util.HashMap;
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
/// Breaking inputs: two in one poll, one running, one offered, the other ways to select the module, a neighbour that only compiles it, a job behind the passed-over one,
/// a small one behind the reservation of a wide one, and a stream of them.
class FixedPortsCoreTest {
    private static final String FORGE = "-f aether/forge/forge-tests/pom.xml -Pwith-e2e verify";
    private static final String NODE = "-pl aether/node -am verify";

    private static Spec build(String repo, String args) {
        return build(repo, args, 600);
    }

    private static Spec build(String repo, String args, int runSeconds) {
        return Spec.parse(RawSpec.rawSpec(repo, SHA, "build", List.of(args.split(" ")), List.of(), List.of(), Option.none(), 1, false, List.of(), false, "host",
                                          Option.some(runSeconds)),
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
                            "-Pwith-e2e -pl aether/forge/forge-core -amd verify",
                            "-Pwith-e2e -f aether/pom.xml -pl forge/forge-tests verify", "-f aether/forge/pom.xml -Pwith-e2e -pl forge-tests verify",
                            "-f aether/forge/pom.xml -Pwith-e2e -pl forge-core/../forge-tests verify", "-f aether/node/pom.xml -Pwith-e2e -pl ../forge/forge-tests verify",
                            "-Pwith-e2e -pl !aether/node verify", "-Pwith-e2e -pl !aether/node,!:forge-core verify", "-f aether/pom.xml -Pwith-e2e -pl !aether/forge/forge-tests verify",
                            "-P+with-e2e verify", "-Pwith-e2e -pl +aether/forge/forge-tests verify", "-Pwith-e2e -pl ${modules} verify", "-f ${pom} -pl aether/node verify"})
    void everyWayToRunTheModule_isSeen(String args) {
        assertThat(offered(90, job("h1", FORGE), queued("other0000001", args))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"-Pwith-e2e -pl aether/forge/forge-tests -am test-compile", "-Pwith-e2e -pl aether/forge/forge-tests -am test", "-pl aether/forge/forge-core -am verify", "verify",
                            "-Pwith-e2e -pl aether/node -am verify", "-f aether/node/pom.xml -Pwith-e2e verify",
                            "-Pwith-e2e -pl !aether/forge/forge-tests verify", "-Pwith-e2e -pl !:forge-tests verify", "-f aether/pom.xml -Pwith-e2e -pl !forge/forge-tests verify",
                            "-f aether/pom.xml -Pwith-e2e -pl node verify", "-pl !aether/node verify", "-Pwith-e2e -pl aether/forge/forge-core,!aether/node verify"})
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

    /// The wide ticket holds the reservation; a small one that takes its ports would start in the memory left over, end after the wide one could start, and hold it back.
    @Test
    void behindTheReservationOfAWideOne_aSmallOneWaits_andAJobWithoutThePortsStarts() {
        var node = row("job000000001", NODE, 60, 0, Running.running(host("h1"), 1, false, Option.some(at(0))));
        var wide = row("forge0000002", FORGE, 60, 5, Waiting.waiting());

        var walk = walk(40, node, wide, queued("forge0000003", FORGE), queued("node00000001", NODE));

        assertThat(walk.reservation().map(reservation -> reservation.head().text())).isEqualTo(Option.some("forge0000002"));
        assertThat(walk.offers()).extracting(offer -> offer.id().text()).containsExactly("node00000001");
    }

    /// While a small one runs, the wide one is passed over without a reservation and the memory it waits for goes to others. So a small one that ends before the wide one
    /// could start delays it too, and a stream of them would hold it back for ever: none of them starts behind the wide one's reservation. One poll a minute; a small one
    /// runs 3 minutes and says 1, a node job runs 9 and says 60, and there is always the next one of each.
    @Test
    void aStreamOfSmallOnes_neverHoldsAWideOneBack() {
        var endsAt = new HashMap<String, Integer>();
        var running = new ArrayList<Ticket>();
        var waiting = new ArrayList<Ticket>();

        running.add(streamed("node00000000", NODE, 60, 3600, 0, Running.running(host("h1"), 1, false, Option.some(at(0)))));
        endsAt.put("node00000000", 10);
        waiting.add(streamed("wide00000000", FORGE, 60, 600, 0, Waiting.waiting()));

        for (int i = 1; i <= 40; i++) {
            waiting.add(streamed("small00000" + two(i), FORGE, 10, 60, i, Waiting.waiting()));
            waiting.add(streamed("node000000" + two(i), NODE, 60, 3600, i, Waiting.waiting()));
        }

        for (int minute = 1; minute <= 60; minute++) {
            var now = minute;
            running.removeIf(row -> endsAt.get(row.id().text()) <= now);

            for (var id : startedAt(minute, running, waiting)) {
                if (id.equals("wide00000000")) {
                    assertThat(minute).as("the wide one starts when the job before it ends").isEqualTo(10);

                    return;
                }

                var row = waiting.stream().filter(waits -> waits.id().text().equals(id)).findFirst().orElseThrow();

                waiting.remove(row);
                running.add(Ticket.ticket(row.submission(), 1, Running.running(host("h1"), 1, false, Option.some(at(60L * minute)))));
                endsAt.put(id, minute + (id.startsWith("node") ? 9 : 3));
            }
        }

        assertThat(waiting).extracting(row -> row.id().text()).as("still waiting after an hour").doesNotContain("wide00000000");
    }

    private static List<String> startedAt(int minute, List<Ticket> running, List<Ticket> waiting) {
        var free = 100 - running.stream().mapToLong(row -> row.submission().budget()).sum();
        var rows = new ArrayList<>(running);

        rows.addAll(waiting);

        return Admission.offers(rows, Fleet.fleet(List.of(active("h1", 100, 1, 60L * minute, 100, free))), host("h1"), clock(0, 60L * minute))
                        .offers()
                        .stream()
                        .map(offer -> offer.id().text())
                        .toList();
    }

    private static Ticket streamed(String id, String args, long budget, int runSeconds, int order, TicketState state) {
        return Ticket.ticket(submission(id, build("pragmaticalabs/pragmatica", args, runSeconds), 0, budget, order, 86_400, Option.none()), 1, state);
    }

    private static String two(int number) {
        return String.format("%02d", number);
    }
}
