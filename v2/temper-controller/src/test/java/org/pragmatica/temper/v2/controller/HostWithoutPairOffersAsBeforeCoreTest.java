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
/// rows and the reservations of the digest, over the fleets where the reservation rules of temper#598 and temper#570 say the same as the ones before them: no host is held yet, no
/// ticket is old, no ticket has one host alone among several that could take it, and no exclusive ticket is larger than a host it may run on. The digest was taken at ad1c3f86e, the commit before those rules, by this same test.
/// A later change of the rule for every host changes it on purpose; then take it again from the failure message.
class HostWithoutPairOffersAsBeforeCoreTest {
    private static final String DIGEST = "9ce35d7ce8629b736ca0d7330b37f9d8c8f5e5cdbabe7682d2f300081052527f";
    private static final int FLEETS = 2_000;
    private static final long NOW = 10;

    private static Ticket row(Random random, int number, long budget, boolean exclusive, Option<HostName> pin, TicketState state) {
        var deadline = random.nextInt(8) == 0
                       ? Option.<Integer>none()
                       : Option.some(60 + random.nextInt(5000));

        return Ticket.ticket(submission("t%011d".formatted(number), spec(1, exclusive, deadline), random.nextInt(8), budget, random.nextInt(5), 86_400, pin), 1, state);
    }

    /// temper#570 gives such a ticket a reservation of its own.
    private static boolean oneHostAmongSeveral(List<Ticket> rows, List<Host> hosts) {
        return hosts.size() > 1
               && rows.stream()
                      .filter(Ticket::isWaiting)
                      .map(Ticket::submission)
                      .anyMatch(asked -> hosts.stream().filter(host -> !asked.pinnedElsewhere(host.name()) && host.hNominal() >= asked.budget()).count() == 1);
    }

    /// An exclusive ticket is no longer offered to a host smaller than its memory.
    private static boolean exclusiveOverAHost(List<Ticket> rows, List<Host> hosts) {
        return rows.stream()
                   .filter(Ticket::isWaiting)
                   .map(Ticket::submission)
                   .filter(asked -> asked.exclusive())
                   .anyMatch(asked -> hosts.stream().anyMatch(host -> !asked.pinnedElsewhere(host.name()) && host.hNominal() < asked.budget()));
    }

    /// Empty for a fleet the digest leaves out.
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

            hosts.add(host);
        }

        for (int ticket = 1 + random.nextInt(8); ticket > 0; ticket--) {
            var pin = random.nextInt(6) == 0 ? Option.some(host("h" + random.nextInt(count))) : Option.<HostName>none();

            rows.add(row(random, rows.size(), 1 + random.nextInt(random.nextBoolean() ? 20 : 120), random.nextInt(8) == 0, pin, Waiting.waiting()));
        }

        if (oneHostAmongSeveral(rows, hosts) || exclusiveOverAHost(rows, hosts)) {
            return "";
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
        int compared = 0;
        int offers = 0;
        int reservations = 0;
        int backfills = 0;

        for (long seed = 0; seed < FLEETS; seed++) {
            var walked = walked(seed);

            if (walked.isEmpty()) {
                continue;
            }

            compared++;
            boolean reservedHere = walked.contains("@h0");

            digest.update(walked.getBytes(StandardCharsets.UTF_8));
            offers += walked.startsWith("[]") ? 0 : 1;
            reservations += walked.endsWith("[]\n") ? 0 : 1;
            backfills += reservedHere && !walked.startsWith("[]") ? 1 : 0;
        }

        assertThat(List.of(offers, reservations, backfills)).as("fleets with an offer, a reservation, an offer on the reserving host").allMatch(seen -> seen > FLEETS / 50);
        assertThat(compared).as("fleets compared").isGreaterThan(FLEETS / 4);
        assertThat(HexFormat.of().formatHex(digest.digest())).isEqualTo(DIGEST);
    }
}
