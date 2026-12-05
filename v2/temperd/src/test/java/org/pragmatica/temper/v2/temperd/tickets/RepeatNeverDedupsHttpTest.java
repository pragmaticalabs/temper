package org.pragmatica.temper.v2.temperd.tickets;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;

import static org.assertj.core.api.Assertions.assertThat;

/// VR8 through HTTP, against a real PostgreSQL (S3.md `RepeatNeverDedupsTest`; the core's own is `RepeatNeverDedupsCoreTest`).
/// Breaking input: a `--repeat` or `--fresh` submit of a spec whose twin is already `INGESTED` `PASSED`. It never answers
/// `dedup-of`: each submit is a new ticket and its row stores no key (the second submit would hit it otherwise). The control
/// is the same sequence with a plain spec, which dedups, so a vacuous setup cannot pass.
class RepeatNeverDedupsHttpTest extends SubmitTestBase {
    @Test
    void submit_repeatSpecAfterItsTwinPassed_isANewTicketWithNoKey() throws Exception {
        assertNeverDedups(raw(Option.some(4), 3, false));
    }

    @Test
    void submit_freshSpecAfterItsTwinPassed_isANewTicketWithNoKey() throws Exception {
        assertNeverDedups(raw(Option.some(4), 1, true));
    }

    @Test
    void submit_plainSpecAfterItsTwinPassed_isADedupControl() throws Exception {
        host("h1", "ACTIVE", 64, "now()");
        passed(idOf(submit(raw(4))));

        assertThat(isDedup(submit(raw(4)))).isTrue();
    }

    private void assertNeverDedups(RawSpec spec) throws Exception {
        host("h1", "ACTIVE", 64, "now()");

        var first = submit(spec);

        assertThat(first.statusCode()).as(first.body()).isEqualTo(200);
        passed(idOf(first));

        var again = submit(spec);

        assertThat(again.statusCode()).as(again.body()).isEqualTo(200);
        assertThat(isDedup(again)).isFalse();
        assertThat(idOf(again)).isNotEqualTo(idOf(first));
        assertThat(harness.queryString("SELECT count(*) FROM tickets WHERE dedup_key IS NOT NULL")).isEqualTo("0");
        assertThat(tickets()).isEqualTo(2);
    }
}
