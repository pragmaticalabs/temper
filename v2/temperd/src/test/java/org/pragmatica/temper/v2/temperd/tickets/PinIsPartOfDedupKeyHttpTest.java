package org.pragmatica.temper.v2.temperd.tickets;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;

import static org.assertj.core.api.Assertions.assertThat;

/// #493 through HTTP, against a real PostgreSQL: a host pin is part of VR8's key. Breaking input: two identical specs pinned to two
/// different hosts, the first one `PASSED`, answered `dedup-of <first>`, a green for a host that never ran it. A pinned submit never
/// dedups onto an unpinned ticket nor onto another host's ticket, and an unpinned one never onto a pinned ticket; the same pin
/// still dedups.
class PinIsPartOfDedupKeyHttpTest extends SubmitTestBase {
    @Test
    void submit_sameSpecPinnedToAnotherHostAfterAPassedRecord_isANewTicket() throws Exception {
        host("h1", "ACTIVE", 64, "now()");
        host("h2", "ACTIVE", 64, "now()");
        var first = idOf(submit(raw(4), Option.some("h1")));

        passed(first);

        var other = submit(raw(4), Option.some("h2"));

        assertThat(isDedup(other)).isFalse();
        assertThat(idOf(other)).isNotEqualTo(first);
        assertThat(tickets()).isEqualTo(2);
    }

    @Test
    void submit_pinnedAfterAnUnpinnedPassedRecord_isANewTicket() throws Exception {
        host("h1", "ACTIVE", 64, "now()");
        var first = idOf(submit(raw(4)));

        passed(first);

        var pinned = submit(raw(4), Option.some("h1"));

        assertThat(isDedup(pinned)).isFalse();
        assertThat(idOf(pinned)).isNotEqualTo(first);
        assertThat(tickets()).isEqualTo(2);
    }

    @Test
    void submit_unpinnedAfterAPinnedPassedRecord_isANewTicket() throws Exception {
        host("h1", "ACTIVE", 64, "now()");
        var first = idOf(submit(raw(4), Option.some("h1")));

        passed(first);

        var unpinned = submit(raw(4));

        assertThat(isDedup(unpinned)).isFalse();
        assertThat(idOf(unpinned)).isNotEqualTo(first);
        assertThat(tickets()).isEqualTo(2);
    }

    @Test
    void submit_sameSpecPinnedToTheSameHostAfterAPassedRecord_answersDedupOfTheRecord() throws Exception {
        host("h1", "ACTIVE", 64, "now()");
        var first = idOf(submit(raw(4), Option.some("h1")));

        passed(first);

        var again = submit(raw(4), Option.some("h1"));

        assertThat(isDedup(again)).isTrue();
        assertThat(idOf(again)).isEqualTo(first);
        assertThat(tickets()).isEqualTo(1);
    }
}
