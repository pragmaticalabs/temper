package org.pragmatica.temper.v2.controller;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// O-1224: absent is exactly today's behaviour. The walk over 2000 random fleets of hosts without a pair, with bookings of at most `H`, gives the offers, the
/// rows and the reservations of the digest. It was first taken at c44cb1ccf, the commit before the placement rules knew the pair, and again when a host began to keep its
/// reservation (temper#598).
/// A later change of the rule for every host changes it on purpose; then take it again from the failure message.
class HostWithoutPairOffersAsBeforeCoreTest {
    private static final String DIGEST = "7f057213d1e97576c2e803799f27f1df2becff5b73d601ed2de4dad8e5371851";
    private static final int FLEETS = 2_000;
    private static final long NOW = 10;

    private static Ticket row(Random random, int number, long budget, boolean exclusive, Option<HostName> pin, TicketState state) {
        var deadline = random.nextInt(8) == 0
                       ? Option.<Integer>none()
                       : Option.some(60 + random.nextInt(5000));

        return Ticket.ticket(submission("t%011d".formatted(number), spec(1, exclusive, deadline), random.nextInt(8), budget, random.nextInt(5), 86_400, pin), 1, state);
    }

    private static String walked(long seed) {
        var random = new Random(seed);
        var hosts = new ArrayList<Host>();
        var rows = new ArrayList<Ticket>();
        int count = 1 + random.nextInt(4);

        for (int i = 0; i < count; i++) {
            var name = "h" + i;
            long h = 20 + random.nextInt(100);
            long running = 0;
            long offered = 0;

            for (int job = random.nextInt(6); job > 0; job--) {
                long budget = 1 + random.nextInt(40);
                boolean open = random.nextInt(3) == 0;

                if (running + offered + budget <= h) {
                    rows.add(row(random, rows.size(), budget, false, Option.none(),
                                 open
                                 ? Offered.offered(host(name), 1, 1, at(random.nextInt(4) == 0 ? -20 : 5))
                                 : Running.running(host(name), 1, false, Option.some(at(-random.nextInt(50))))));
                    running += open ? 0 : budget;
                    offered += open ? budget : 0;
                }
            }

            long unknown = random.nextInt(4) == 0 ? random.nextLong(h - running - offered + 1) : 0;
            var report = report(h, h - running - unknown).withIdleSince(random.nextBoolean() ? Option.some(at(0)) : Option.none());
            var host = Host.host(host(name), HostState.ACTIVE, h + (random.nextInt(4) == 0 ? 10 : 0), Option.some(1L), Option.some(at(0)), Option.none(), Option.some(report));

            hosts.add(random.nextInt(3) == 0 ? host.reserved(id("t%011d".formatted(random.nextInt(30))), at(0)) : host);
        }

        for (int ticket = 1 + random.nextInt(8); ticket > 0; ticket--) {
            var pin = random.nextInt(6) == 0 ? Option.some(host("h" + random.nextInt(count))) : Option.<HostName>none();

            rows.add(row(random, rows.size(), 1 + random.nextInt(random.nextBoolean() ? 20 : 120), random.nextInt(8) == 0, pin, Waiting.waiting()));
        }

        var queue = rows.stream().filter(row -> !(row.state() instanceof Running running) || running.host().text().equals("h0")).toList();
        var admission = Admission.offers(queue, Fleet.fleet(hosts), host("h0"), clock(0, NOW), random.nextInt(5) == 0 ? 1 + random.nextInt(5) : 0);

        return admission.offers().stream().map(offer -> offer.id().text()).toList()
               + " " + admission.changed().stream().map(row -> row.id().text() + "=" + row.state().text()).toList()
               + " " + admission.reservations().stream().map(held -> held.head().text() + "@" + held.host().text()).toList() + "\n";
    }

    @Test
    void overRandomFleets_theOffersTheRowsAndTheReservation_areThoseOfTheCommitBefore() throws Exception {
        var digest = MessageDigest.getInstance("SHA-256");
        int offers = 0;
        int reservations = 0;
        int backfills = 0;

        for (long seed = 0; seed < FLEETS; seed++) {
            var walked = walked(seed);
            boolean reservedHere = walked.contains("@h0");

            digest.update(walked.getBytes(StandardCharsets.UTF_8));
            offers += walked.startsWith("[]") ? 0 : 1;
            reservations += walked.endsWith("[]\n") ? 0 : 1;
            backfills += reservedHere && !walked.startsWith("[]") ? 1 : 0;
        }

        assertThat(List.of(offers, reservations, backfills)).as("fleets with an offer, a reservation, an offer on the reserving host").allMatch(seen -> seen > FLEETS / 50);
        assertThat(HexFormat.of().formatHex(digest.digest())).isEqualTo(DIGEST);
    }
}
