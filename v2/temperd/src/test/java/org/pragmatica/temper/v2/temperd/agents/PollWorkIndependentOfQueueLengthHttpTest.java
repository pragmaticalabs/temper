package org.pragmatica.temper.v2.temperd.agents;

import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// C-QUEUE-CONVOY (v2), G-S4, C-V277-R1 item 1: the ruled enforcer is "O(1) work under the queue lock", so the test pins the WORK, not the time. The
/// work of one poll is counted by PostgreSQL itself (`pg_stat_statements`, reset before the poll): the statements it issued over `tickets` and `hosts`
/// and the rows they returned or wrote, with `WAITING` tickets 1, 200 and 1000 in the queue. A poll that reads (or locks) the queue grows with it.
/// K, what the bound is: a poll reads at most `SCAN_CAP` rows twice (the head and the tickets that fit) and its own few rows, so its rows are at most
/// `3 * SCAN_CAP + SLACK`. The slack is headroom over the rows that are not a LIMIT read: the host rows the poll reads and writes, the claim and the offer's
/// write (measured 5 rows beyond `2 * SCAN_CAP`, before the third page: 133 against 128); 16 is that count rounded up to a margin, not tuned to pass. The equality is pinned at
/// 200 and 1000 (the counts are equal only from the queue length at which both candidate reads are full), and 1 is pinned to the same statements and to
/// no more rows. Retention's statement (`UPDATE archives ...`, `Retention.atPoll`, its own transaction after the poll's, once per clock hour) is not
/// the poll's work and is excluded BY IDENTITY (statements over `archives`), not by warm-up; the N=200 poll is made the first of an hour (guard row set to
/// the epoch), so the test stays green whichever hour boundary a run crosses.
class PollWorkIndependentOfQueueLengthHttpTest extends AgentsTestBase {
    private static final int SCAN_CAP = PollTransaction.SCAN_CAP;
    private static final int SLACK = 16;
    private static final String COUNTED = "SELECT coalesce(sum(calls), 0) || ' ' || coalesce(sum(rows), 0) FROM public.pg_stat_statements"
                                        + " WHERE dbid = (SELECT oid FROM pg_database WHERE datname = current_database())"
                                        + " AND query ~* '\\m(tickets|hosts)\\M' AND query !~* '\\marchives\\M' AND query NOT LIKE '%pg_stat_statements%'";

    private static final String TEXTS = "SELECT string_agg(calls || 'x ' || left(regexp_replace(query, '\\s+', ' ', 'g'), 90), ' || ' ORDER BY query) FROM public.pg_stat_statements"
                                      + " WHERE dbid = (SELECT oid FROM pg_database WHERE datname = current_database())"
                                      + " AND query ~* '\\m(tickets|hosts)\\M' AND query !~* '\\marchives\\M' AND query NOT LIKE '%pg_stat_statements%'";

    record Work(long statements, long rows) {
        @Override
        public String toString() {
            return statements + " statements, " + rows + " rows";
        }
    }

    @Test
    void pollWork_atTwoHundredAndAThousandWaiting_isTheSameAndWithinK() throws Exception {
        execute("CREATE EXTENSION IF NOT EXISTS pg_stat_statements SCHEMA public");
        insertHost(HOST_A, "ACTIVE", 1);
        insertHost(HOST_B, "ACTIVE", 1);
        var atOne = work(1, false);
        var atTwoHundred = work(200, true);
        var atAThousand = work(1000, false);
        var summary = "N=1: " + atOne + "; N=200: " + atTwoHundred + "; N=1000: " + atAThousand;

        System.out.println("POLLWORK " + summary);
        assertThat(atTwoHundred.rows()).as("rows at N=200 within K = 3 * " + SCAN_CAP + " + " + SLACK + "; " + summary).isLessThanOrEqualTo(3 * SCAN_CAP + SLACK);
        assertThat(atAThousand.rows()).as("rows at N=1000 equal rows at N=200; " + summary).isEqualTo(atTwoHundred.rows());
        assertThat(atAThousand.statements()).as("statements at N=1000 equal statements at N=200; " + summary).isEqualTo(atTwoHundred.statements());
        assertThat(atOne.statements()).as("statements at N=1 equal statements at N=200; " + summary).isEqualTo(atTwoHundred.statements());
        assertThat(atOne.rows()).as("rows at N=1 no more than at N=200; " + summary).isLessThanOrEqualTo(atTwoHundred.rows());
    }

    /// `retentionDue`: the poll is the first of a clock hour (the guard row is set to the epoch), as a poll that crosses an hour boundary (hh:59:59 to
    /// hh:00:00) between two measured polls would be; the count must not depend on it.
    private Work work(int waiting, boolean retentionDue) throws Exception {
        sql("DELETE FROM tickets");
        insertWaiting(waiting);
        if (retentionDue) {
            sql("INSERT INTO retention_runs(id, hour_start, runs) VALUES (1, 'epoch', 1) ON CONFLICT (id) DO UPDATE SET hour_start = 'epoch'");
        }
        sql("SELECT public.pg_stat_statements_reset()");
        var offered = answer(post(HOST_A, pollFree(1, 1, List.of()))).offers();
        var counted = new ArrayList<>(List.of(query(COUNTED).split(" ")));

        System.out.println("POLLSTATEMENTS N=" + waiting + " " + query(TEXTS));

        assertThat(offered).as("the poll granted the oldest ticket at N=%s", waiting).hasSize(1);
        return new Work(Long.parseLong(counted.get(0)), Long.parseLong(counted.get(1)));
    }

    private void execute(String statement) throws Exception {
        try (var connection = DriverManager.getConnection(jdbcUrl());
             var handle = connection.createStatement()) {
            handle.execute(statement);
        }
    }

    /// `count` plain `WAITING` tickets of budget 1, priority 5, oldest first (as [PollLocksStayBoundedHttpTest]), all of them past `Admission.AGED`, so the page of the kept reservations is full too.
    private void insertWaiting(int count) throws Exception {
        sql("INSERT INTO tickets(id, spec, priority, submitted_at, deadline, budget, source, last_seq, state, state_detail)"
            + " SELECT 'w' || lpad(g::text, 11, '0'), '" + Wire.MAPPER.writeAsString(spec()).unwrap() + "'::jsonb, 5,"
            + " now() - interval '2 hours' - ((" + count + " - g + 1) * interval '1 second'), now() + interval '1 hour', 1, 'source-sha256', 0, 'WAITING', '{}'::jsonb"
            + " FROM generate_series(1, " + count + ") g");
    }
}
