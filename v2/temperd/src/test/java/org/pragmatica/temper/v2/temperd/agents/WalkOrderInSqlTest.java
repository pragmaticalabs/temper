package org.pragmatica.temper.v2.temperd.agents;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.Submission;
import org.pragmatica.temper.v2.controller.Ticket;
import org.pragmatica.temper.v2.controller.WalkOrder;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.assertj.core.api.Assertions.assertThat;


/// The walk's order is written twice, in Java (`WalkOrder.ORDER`) and in SQL (`PollTransaction.WALK`, and its index of V015). A poll reads only the first
/// `SCAN_CAP` rows of the SQL order, so a difference hides tickets from the walk. The table here holds every combination of the rule's inputs, at and
/// beside each limit, submitted over two hours in steps that hit the head start exactly, and both orders must give the same list.
class WalkOrderInSqlTest extends AgentsTestBase {
    private static final long GIB = 1L << 30;

    private static Spec spec(String kind, List<String> tests, List<String> its, boolean exclusive, Option<Integer> deadline) {
        return Spec.parse(RawSpec.rawSpec("pragmaticalabs/temper", SHA, kind, List.of("verify"), tests, its, Option.none(), 1, false,
                                          kind.equals("mutate") ? List.of("m1") : List.of(), exclusive, "host", deadline),
                          64 * GIB)
                   .unwrap();
    }

    private static List<Spec> specs() {
        var specs = new ArrayList<Spec>();

        for (var exclusive : List.of(false, true)) {
            for (var deadline : List.of(Option.<Integer> none(), Option.some(600), Option.some(2700), Option.some(2701))) {
                specs.add(spec("build", List.of(), List.of(), exclusive, deadline));
                specs.add(spec("build", List.of("FooTest"), List.of(), exclusive, deadline));
                specs.add(spec("build", List.of("FooTest"), List.of("FooIT"), exclusive, deadline));
                specs.add(spec("build", List.of(), List.of("FooIT"), exclusive, deadline));
                specs.add(spec("mutate", List.of(), List.of(), exclusive, deadline));
                specs.add(spec("mutate", List.of("FooTest"), List.of(), exclusive, deadline));
                specs.add(spec("mutate", List.of("FooTest"), List.of("FooIT"), exclusive, deadline));
                specs.add(spec("exec", List.of(), List.of(), exclusive, deadline));
            }
        }

        return specs;
    }

    private static Ticket ticket(int seconds, int index, Spec spec, int priority, long budget) {
        var submitted = UtcInstant.fromWire("2026-12-24T10:00:00Z").value().plusSeconds(seconds);

        return Ticket.waiting(Submission.submission(TicketId.fromWire(String.format("w%011d", index)), spec, priority, UtcInstant.fromWire(submitted.toString()),
                                                    UtcInstant.fromWire("2027-12-24T10:00:00Z"), budget, Option.none(), "source-sha256",
                                                    spec.dedupKey("v1", Option.none())));
    }

    private static List<Ticket> tickets() {
        var tickets = new ArrayList<Ticket>();

        for (var priority : List.of(0, 4, 5, 10)) {
            for (var budget : List.of(4 * GIB, 6 * GIB, 6 * GIB + 1)) {
                for (var spec : specs()) {
                    tickets.add(ticket(tickets.size() % 97 * 75, tickets.size() + 1, spec, priority, budget));
                }
            }
        }

        return tickets;
    }

    private static String row(Ticket ticket) {
        var submission = ticket.submission();

        return "('" + ticket.id().text() + "', '" + Wire.MAPPER.writeAsString(submission.spec()).unwrap() + "'::jsonb, " + submission.priority() + ", '"
               + submission.submittedAt().value() + "', '" + submission.deadline().value() + "', " + submission.budget() + ", 'source-sha256', 0, 'WAITING', '{}'::jsonb)";
    }

    private void insert(List<Ticket> tickets) throws Exception {
        sql("INSERT INTO tickets(id, spec, priority, submitted_at, deadline, budget, source, last_seq, state, state_detail) VALUES "
            + tickets.stream().map(WalkOrderInSqlTest::row).collect(Collectors.joining(", ")));
    }

    @Test
    void bothOrders_giveTheSameList_overEveryCombinationOfTheRulesInputs() throws Exception {
        var tickets = tickets();
        var shuffled = new ArrayList<>(tickets);

        Collections.shuffle(shuffled, new Random(1));
        insert(shuffled);

        var expected = tickets.stream().sorted(WalkOrder.ORDER).map(ticket -> ticket.id().text()).toList();
        var read = List.of(query("SELECT string_agg(id, ',' ORDER BY place) FROM (SELECT t.id, row_number() OVER (" + PollTransaction.WALK + ") AS place FROM tickets t) walked").split(","));

        assertThat(tickets.stream().filter(ticket -> WalkOrder.goesFirst(ticket.submission())).count()).as("the table holds quick jobs: 2 priorities x 2 budgets x 2 deadlines x 4 specs").isEqualTo(32);
        assertThat(read).isEqualTo(expected);
    }

    /// The index answers the head read alone: a plan with a sort would read every waiting row at each poll.
    @Test
    void theHeadRead_isAnIndexScanWithoutASort() throws Exception {
        insert(tickets());
        sql("ANALYZE tickets");

        var plan = query("EXPLAIN (FORMAT JSON) SELECT t.id FROM tickets t WHERE t.state = 'WAITING'" + PollTransaction.ORDER);

        assertThat(plan).contains("tickets_waiting_order").doesNotContain("Sort");
    }

    /// Through the poll itself, past the scan cap: 100 older builds that fit, then one quick job, and a free slot for one.
    private void insertAHundredBuildsThenAQuickJob() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        sql("UPDATE hosts SET h_nominal = " + 40 * GIB);
        var queued = new ArrayList<Ticket>();
        for (var index = 1; index <= 100; index++) {
            queued.add(ticket(index, 100 + index, spec("build", List.of(), List.of(), false, Option.some(2700)), 0, 4 * GIB));
        }
        queued.add(ticket(200, 900, spec("build", List.of("FooTest"), List.of(), false, Option.some(2700)), 0, 4 * GIB));
        insert(queued);
    }

    @Test
    void aPollWithOneFreePlace_offersTheQuickJobBehindAHundredOlderBuilds() throws Exception {
        insertAHundredBuildsThenAQuickJob();
        sql("UPDATE tickets SET submitted_at = submitted_at + (now() - timestamptz '2026-12-24T10:10:00Z')");

        var answer = answer(post(HOST_A, pollFree(1, 4 * GIB, List.of())));

        assertThat(answer.offers()).extracting(offer -> offer.id().value()).containsExactly(String.format("w%011d", 900));
    }

    /// #598: the same queue, every ticket past `Admission.AGED`: the oldest goes first, and the quick job's head start is gone.
    @Test
    void aPollWithOneFreePlace_offersTheOldestBuild_whenAllHaveWaitedOverAnHour() throws Exception {
        insertAHundredBuildsThenAQuickJob();

        var answer = answer(post(HOST_A, pollFree(1, 4 * GIB, List.of())));

        assertThat(answer.offers()).extracting(offer -> offer.id().value()).containsExactly(String.format("w%011d", 101));
    }

    /// #602: one older build, then more quick jobs than a poll reads (`SCAN_CAP` + 1), all submitted over an hour after it.
    private void insertOlderThanSixtyFiveQuickJobs(Ticket older) throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        sql("UPDATE hosts SET h_nominal = " + 40 * GIB);
        var queued = new ArrayList<>(List.of(older));
        for (var index = 1; index <= PollTransaction.SCAN_CAP + 1; index++) {
            queued.add(ticket(3600 + index, 100 + index, spec("build", List.of("FooTest"), List.of(), false, Option.some(2700)), 0, 4 * GIB));
        }
        insert(queued);
    }

    @Test
    void anOlderBuild_isOfferedAlthoughSixtyFiveQuickJobsWait() throws Exception {
        insertOlderThanSixtyFiveQuickJobs(ticket(0, 1, spec("build", List.of(), List.of(), false, Option.some(2700)), 0, 4 * GIB));

        var answer = answer(post(HOST_A, pollFree(1, 4 * GIB, List.of())));

        assertThat(answer.offers()).extracting(offer -> offer.id().value()).containsExactly(String.format("w%011d", 1));
    }

    @Test
    void anOlderWideBuild_keepsItsReservationAlthoughSixtyFiveQuickJobsWait() throws Exception {
        insertOlderThanSixtyFiveQuickJobs(ticket(0, 1, spec("build", List.of(), List.of(), false, Option.some(2700)), 0, 32 * GIB));

        assertThat(answer(post(HOST_A, pollFree(1, 8 * GIB, List.of()))).offers()).as("8 GiB free: the host drains for the 32 GiB build").isEmpty();
    }

    /// A row whose spec is no spec is still stored: the index's expression never fails on it (temper#556 keeps such rows readable as unreadable).
    @Test
    void malformedSpecs_areStoredAndNeverGoFirst() throws Exception {
        for (var spec : List.of("{}", "[]", "\"x\"", "{\"kind\":\"build\",\"exclusive\":false,\"tests\":7,\"its\":[],\"run_deadline_seconds\":\"soon\"}",
                                "{\"kind\":\"mutate\",\"exclusive\":false,\"run_deadline_seconds\":null}")) {
            sql("DELETE FROM tickets");
            sql("INSERT INTO tickets(id, spec, priority, submitted_at, deadline, budget, source, last_seq, state, state_detail)"
                + " VALUES ('w00000000001', '" + spec + "'::jsonb, 0, now(), now(), 1, 'source-sha256', 0, 'WAITING', '{}'::jsonb)");

            assertThat(query("SELECT " + PollTransaction.HEAD_START + " FROM tickets t")).as(spec).isEqualTo("00:00:00");
        }
    }
}
