package org.pragmatica.temper.v2.temperd.admin;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Accepted;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Partitions;

import static org.assertj.core.api.Assertions.assertThat;


/// #556: a `tickets` row this release cannot decode (here: a `spec` that is no spec) does not stop the poll. It is never written, the memory an
/// unaccepted fresh offer of it holds is not given away, a drain works and a retire refuses by name. Breaking input: one bad row in each of
/// `WAITING`, `OFFERED` and `RUNNING`.
class UnreadableRowPollHttpTest extends AdminTestBase {
    private static final String BAD = "badrow000000";
    private static final String SMALL = "goodsmall000";
    private static final String LARGE = "goodlarge000";
    private static final String GOOD = "goodrow00000";
    private static final String COLUMNS = "SELECT spec::text || '|' || state || '|' || state_detail::text || '|' || last_seq || '|' || budget"
                                          + " FROM tickets WHERE id = '" + BAD + "'";

    @Test
    void aBadWaitingRowAtTheHead_isSkippedAndUntouched() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        waiting(BAD, 1, 120);
        unreadable(BAD);
        waiting(GOOD, 1, 60);

        var before = query(COLUMNS);

        assertThat(offeredBy(free(100))).containsExactly(GOOD);
        assertThat(query(COLUMNS)).isEqualTo(before);
    }

    @Test
    void aPageFullOfBadWaitingRows_doesNotHideTheGoodOneBehind() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        sql("INSERT INTO tickets(id, spec, priority, submitted_at, deadline, budget, source, last_seq, state, state_detail)"
            + " SELECT 'bad' || lpad(n::text, 9, '0'), '{\"x\":1}'::jsonb, 5, now() - interval '5 minutes', now() + interval '1 hour', 1,"
            + " 'source-sha256', 0, 'WAITING', '{}'::jsonb FROM generate_series(1, 70) AS n");
        waiting(GOOD, 1, 60);

        assertThat(offeredBy(free(100))).containsExactly(GOOD);
    }

    @Test
    void aBadRunningRowListedAccepted_isInNeitherListAndUntouched() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket(BAD, "RUNNING", running(HOST_A, 1), 1);
        unreadable(BAD);

        var before = query(COLUMNS);
        var answer = answered(poll(1, List.of(accepted(BAD, 1))));

        assertThat(answer.running()).extracting(id -> id.value()).doesNotContain(BAD);
        assertThat(answer.revoked()).extracting(id -> id.value()).doesNotContain(BAD);
        assertThat(query(COLUMNS)).isEqualTo(before);
    }

    @Test
    void aBadFreshOfferedRow_keepsItsBudgetUntilTheOfferLifetimePasses() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket(BAD, "OFFERED", offered(HOST_A, 1, 1), 1);
        sql("UPDATE tickets SET budget = 60 WHERE id = '" + BAD + "'");
        unreadable(BAD);
        waiting(SMALL, 30, 120);
        waiting(LARGE, 50, 60);

        var before = query(COLUMNS);

        assertThat(offeredBy(free(100))).containsExactly(SMALL);
        assertThat(query("SELECT report->>'free' FROM hosts WHERE name = '" + HOST_A + "'")).as("the stored report keeps the true free")
                  .isEqualTo("100");
        assertThat(query(COLUMNS)).isEqualTo(before);

        sql("UPDATE tickets SET state_detail = jsonb_set(state_detail, '{at}', to_jsonb('" + Instant.now().minusSeconds(60)
            + "'::text)) WHERE id = '" + BAD + "'");

        assertThat(offeredBy(free(100))).contains(LARGE);
    }

    @Test
    void aBadFreshOfferedRow_keepsAnExclusiveTicketBack() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket(BAD, "OFFERED", offered(HOST_A, 1, 1), 1);
        unreadable(BAD);
        waiting(GOOD, 30, 60);
        sql("UPDATE tickets SET spec = jsonb_set(spec, '{exclusive}', 'true') WHERE id = '" + GOOD + "'");

        assertThat(offeredBy(free(100))).isEmpty();
    }

    @Test
    void aBadRunningRow_letsADrainThroughAndRefusesARetireByName() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket(BAD, "RUNNING", running(HOST_A, 1), 1);
        unreadable(BAD);

        var before = query(COLUMNS);

        assertThat(admin("/api/v1/hosts/" + HOST_A + "/drain?cause=ours", OPS_KEY).statusCode()).isEqualTo(200);

        var retired = admin("/api/v1/hosts/" + HOST_A + "/retire?cause=ours", OPS_KEY);

        assertThat(retired.statusCode()).isEqualTo(409);
        assertThat(retired.body()).contains(BAD);
        assertThat(query("SELECT state FROM hosts WHERE name = '" + HOST_A + "'")).isEqualTo("DRAINING");
        assertThat(query(COLUMNS)).isEqualTo(before);
        assertThat(poll(HOST_A, poll(1, List.of())).statusCode()).isEqualTo(200);
    }

    /// A `WAITING` row of budget `budget` submitted `ago` seconds before now.
    private void waiting(String id, long budget, long ago) throws Exception {
        insertTicket(id, "WAITING", "{}", 0);
        sql("UPDATE tickets SET budget = " + budget + ", submitted_at = now() - interval '" + ago + " seconds' WHERE id = '" + id + "'");
    }

    private void unreadable(String id) throws Exception {
        sql("UPDATE tickets SET spec = '{\"x\":1}'::jsonb WHERE id = '" + id + "'");
    }

    private static PollBody free(long free) {
        return new PollBody(1, "v1", "terms", 100, free, 0, 0, 0, Partitions.partitions(0, 0, 0), List.<Accepted> of(), List.of(), List.of(),
                            List.of(), List.of(), List.of());
    }

    private AnswerBody answered(PollBody body) throws Exception {
        var response = poll(HOST_A, body);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return answer(response);
    }

    private List<String> offeredBy(PollBody body) throws Exception {
        return answered(body).offers()
                             .stream()
                             .map(offer -> offer.id().value())
                             .toList();
    }
}
