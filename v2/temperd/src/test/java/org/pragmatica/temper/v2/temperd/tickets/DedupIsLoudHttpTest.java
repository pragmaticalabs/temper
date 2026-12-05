package org.pragmatica.temper.v2.temperd.tickets;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.temperd.tickets.TemperdHarness.json;

/// VR8 through HTTP, against a real PostgreSQL (S3.md `DedupIsLoudTest`; the core's own is `DedupIsLoudCoreTest`). Breaking input:
/// a submit whose key hits an `INGESTED` `PASSED` record, or a running ticket that is not host-silent, must answer `dedup-of <id>`
/// (`dedup: true`, the id of the existing ticket, the text a CLI prints), and write no row: never a new id passed off as the
/// answer. The same key does not hit a ticket that is only `WAITING` (VR8 names a record and a running ticket), and a key that
/// differs in its agent version is another key.
class DedupIsLoudHttpTest extends SubmitTestBase {
    @Test
    void submit_samePlainSpecAfterAPassedRecord_answersDedupOfTheRecordAndWritesNoRow() throws Exception {
        host("h1", "ACTIVE", 64, "now()");
        var first = idOf(submit(raw(4)));

        passed(first);

        var again = submit(raw(4));

        assertThat(again.statusCode()).isEqualTo(200);
        assertThat(isDedup(again)).isTrue();
        assertThat(idOf(again)).isEqualTo(first);
        assertThat(json(again.body()).get("text").asString()).isEqualTo("dedup-of " + first);
        assertThat(tickets()).isEqualTo(1);
    }

    @Test
    void submit_samePlainSpecWhileARunningTicketOnALiveHostHasIt_answersDedupOfTheRunningTicket() throws Exception {
        host("h1", "ACTIVE", 64, "now()");
        var first = idOf(submit(raw(4)));

        running(first, "h1");

        var again = submit(raw(4));

        assertThat(isDedup(again)).isTrue();
        assertThat(idOf(again)).isEqualTo(first);
        assertThat(tickets()).isEqualTo(1);
    }

    @Test
    void submit_samePlainSpecWhileTheFirstOnlyWaits_isANewTicket() throws Exception {
        host("h1", "ACTIVE", 64, "now()");
        var first = idOf(submit(raw(4)));

        var again = submit(raw(4));

        assertThat(isDedup(again)).isFalse();
        assertThat(idOf(again)).isNotEqualTo(first);
        assertThat(tickets()).isEqualTo(2);
    }

    @Test
    void submit_samePlainSpecFromAnotherAgentVersion_isNotADedup() throws Exception {
        host("h1", "ACTIVE", 64, "now()");
        var first = idOf(submit(raw(4)));

        passed(first);

        var other = submit(raw(4), Option.none(), "v2");

        assertThat(isDedup(other)).isFalse();
        assertThat(idOf(other)).isNotEqualTo(first);
    }
}
