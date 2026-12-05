package org.pragmatica.temper.v2.temperd.tickets;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.temperd.rows.ControllerClock;

import static org.assertj.core.api.Assertions.assertThat;

/// VR8 and IB5 through HTTP, against a real PostgreSQL (S3.md `DedupSkipsSilentTest`; the core's own is `DedupSkipsSilentCoreTest`).
/// Breaking input: "a dedup onto a silent ticket". A running ticket whose host has not polled within `T` = 60 s of
/// `max(last_poll, controller_started_at)` is never a dedup target. Silence is read against the start of the running process, so the
/// test places the start of the process `T` + 2 s in the past (`temperd.started-at`, the seam of the Fleet and Tunnel tests: no
/// wait, no timing) with the host's last poll old; before that, with the host just polled, the same submit hits the ticket (the
/// control), so the new id afterwards is the silence and nothing else.
class DedupSkipsSilentHttpTest extends SubmitTestBase {
    private static final Duration PAST_T = Duration.ofSeconds(62);

    @AfterEach
    void unplaceTheStart() {
        System.clearProperty(ControllerClock.STARTED_AT_PROPERTY);
    }

    @Test
    void submit_samePlainSpecOntoARunningTicketOnASilentHost_isANewTicketAndOnALiveOneItIsADedup() throws Exception {
        System.setProperty(ControllerClock.STARTED_AT_PROPERTY, Instant.now().minus(PAST_T).toString());
        host("h1", "ACTIVE", 64, "now()");

        var running = idOf(submit(raw(4)));

        running(running, "h1");

        var live = submit(raw(4));

        harness.executeInSchema("UPDATE hosts SET last_poll = now() - interval '10 minutes' WHERE name = 'h1'");

        var silent = submit(raw(4));

        assertThat(isDedup(live)).as("control: a live host's running ticket is a target").isTrue();
        assertThat(idOf(live)).isEqualTo(running);
        assertThat(isDedup(silent)).isFalse();
        assertThat(idOf(silent)).isNotEqualTo(running);
        assertThat(tickets()).isEqualTo(2);
    }
}
