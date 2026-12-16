package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.PollRound.Answered;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Refused;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// #352, C-352c: the seal names EVERY distinct refusal reason with the host and agent version that gave it, as `reason@host/version` joined by `; `, in a stable order (reason, then
/// host, then version). The verdict stays `REFUSED(<reason>)`; the detail is what the one-valued verdict cannot hold. The same set of refusals gives the same string in any arrival order.
class RefusalDetailCoreTest {
    private static final String TICKET = "t00000000001";
    private static final String NET = "net-isolated-unsupported";
    private static final String OVER = "run-deadline-over-max";

    private final Host h1 = running(active("h1", 10, 1, 0), "v-a");
    private final Host h2 = running(active("h2", 10, 1, 0), "v-b");
    private final Fleet fleet = Fleet.fleet(List.of(h1, h2));

    private Ticket refusedBy(Host polling, String version, Ticket row, String reason) {
        var body = Fixtures.poll(version, 1, 10, 10, List.of(), List.of(), List.of(Refused.refused(id(TICKET), reason)), List.of());
        var round = (Answered) PollRound.round(polling, body, List.of(row), fleet, clock(0, 5));

        return round.changed().stream().findFirst().orElse(row);
    }

    private Ticket sealedAfter(Host first, String firstVersion, String firstReason, Host second, String secondVersion, String secondReason) {
        var afterFirst = refusedBy(first, firstVersion, Fixtures.offered(TICKET, first.name().text(), 1, 1, 0), firstReason);

        return refusedBy(second, secondVersion, afterFirst.offeredTo(second.name(), 1, at(1)), secondReason);
    }

    private static String detailOf(Ticket ticket) {
        return ((Sealed) ticket.state()).verdict().text();
    }

    @Test
    void twoHostsWithDifferentReasons_bothAppearWithHostAndVersion() {
        var sealed = sealedAfter(h1, "v-a", NET, h2, "v-b", OVER);

        assertThat(detailOf(sealed)).isEqualTo("REFUSED(net-isolated-unsupported@h1/v-a; run-deadline-over-max@h2/v-b)");
        assertThat(((Sealed) sealed.state()).verdict()).as("the verdict stays REFUSED").isInstanceOf(Verdict.Refused.class);
    }

    @Test
    void twoHostsWithTheSameReason_bothHostsAreListed() {
        assertThat(detailOf(sealedAfter(h1, "v-a", NET, h2, "v-b", NET))).isEqualTo("REFUSED(net-isolated-unsupported@h1/v-a; net-isolated-unsupported@h2/v-b)");
    }

    @Test
    void arrivalOrderSwapped_givesTheIdenticalStringAndVerdict() {
        var forward = sealedAfter(h1, "v-a", NET, h2, "v-b", OVER);
        var swapped = sealedAfter(h2, "v-b", OVER, h1, "v-a", NET);

        assertThat(detailOf(swapped)).isEqualTo(detailOf(forward));
        assertThat(((Sealed) swapped.state()).verdict()).isEqualTo(((Sealed) forward.state()).verdict())
                                                         .isInstanceOfSatisfying(Verdict.Refused.class, refused -> assertThat(refused.reason()).isEqualTo(RefusalReason.NET_ISOLATED_UNSUPPORTED));
    }

    @Test
    void detailOf_listsIdenticalRefusalsOnce_andSortsByReasonThenHostThenVersion() {
        var a = VersionRefusal.versionRefusal(host("h2"), "v1", RefusalReason.NET_ISOLATED_UNSUPPORTED);
        var b = VersionRefusal.versionRefusal(host("h1"), "v2", RefusalReason.RUN_DEADLINE_OVER_MAX);
        var c = VersionRefusal.versionRefusal(host("h1"), "v1", RefusalReason.RUN_DEADLINE_OVER_MAX);

        assertThat(VersionRefusal.detailOf(List.of(b, a, c, a)))
            .isEqualTo("net-isolated-unsupported@h2/v1; run-deadline-over-max@h1/v1; run-deadline-over-max@h1/v2");
    }

    @Test
    void theVerdictAUserReads_carriesBothReasonsWithHostAndVersion() {
        var sealed = sealedAfter(h1, "v-a", NET, h2, "v-b", OVER);
        var served = Reading.served(sealed, Option.none(), fleet, clock(0, 6)).unwrap();
        var shown = served.verdict().map(Verdict::text).or("");

        assertThat(shown).contains("net-isolated-unsupported@h1/v-a").contains("run-deadline-over-max@h2/v-b").startsWith("REFUSED(");
        assertThat(Verdict.verdict(shown).unwrap()).as("the shown text reads back").isEqualTo(served.verdict().unwrap());
    }
}
