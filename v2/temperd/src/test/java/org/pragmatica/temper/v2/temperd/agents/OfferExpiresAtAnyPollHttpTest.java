package org.pragmatica.temper.v2.temperd.agents;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// S3 Invariant B, "Offers are revocable", breaking input "a host dead after an offer": an offer older than `K` (15 s) returns
/// to `WAITING` at ANY poll that reads the row, not only the offered host's: another host's poll re-offers it (seq 2), and the
/// dead host's late accept of seq 1 finds a `WAITING` row and is told `revoked`, never `running`.
class OfferExpiresAtAnyPollHttpTest extends AgentsTestBase {
    @Test
    void poll_ofAnotherHost_reoffersAnExpiredOfferWithTheNextSeq() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertHost(HOST_B, "ACTIVE", 1);
        insertTicket("staleoffer00", "OFFERED", offered(HOST_A, 1, 1, 60), 1);

        var response = post(HOST_B, poll(1, List.of()));

        assertThat(answer(response).offers()).extracting(offer -> offer.id().value() + "/" + offer.seq())
                                             .containsExactly("staleoffer00/2");
        assertThat(query("SELECT state || '/' || last_seq || '/' || (state_detail->>'host') FROM tickets WHERE id = 'staleoffer00'"))
                .isEqualTo("OFFERED/2/" + HOST_B);
    }

    @Test
    void accept_afterTheOfferExpired_isRevokedAndNeverRuns() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("lateaccept00", "OFFERED", offered(HOST_A, 1, 1, 60), 1);

        var response = post(HOST_A, poll(1, List.of(accepted("lateaccept00", 1))));

        assertThat(answer(response).running()).isEmpty();
        assertThat(answer(response).revoked()).extracting(id -> id.value()).containsExactly("lateaccept00");
        assertThat(query("SELECT state FROM tickets WHERE id = 'lateaccept00'")).isNotEqualTo("RUNNING");
        assertThat(query("SELECT audit FROM tickets WHERE id = 'lateaccept00'")).contains("revoked from " + HOST_A);
    }

    @Test
    void offer_withinK_isNotExpiredByAnotherHostsPoll() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertHost(HOST_B, "ACTIVE", 1);
        insertTicket("freshoffer00", "OFFERED", offered(HOST_A, 1, 1, 5), 1);

        var response = post(HOST_B, poll(1, List.of()));

        assertThat(answer(response).offers()).isEmpty();
        assertThat(query("SELECT state || '/' || last_seq FROM tickets WHERE id = 'freshoffer00'")).isEqualTo("OFFERED/1");
    }
}
