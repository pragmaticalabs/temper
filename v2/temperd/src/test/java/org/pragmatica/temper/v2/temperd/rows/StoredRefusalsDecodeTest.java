package org.pragmatica.temper.v2.temperd.rows;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.Report;
import org.pragmatica.temper.v2.controller.Submission;
import org.pragmatica.temper.v2.controller.Ticket;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;
import org.pragmatica.temper.v2.controller.VersionRefusal;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;

/// #352, C-352b: the per-ticket record of who refused at which agent version lives in the row's `state_detail`, so a controller restart keeps it (a restart that forgot it would turn the
/// seal rule into "never seals"). A row written before the record existed has none and still decodes.
class StoredRefusalsDecodeTest {
    private static final String OLD_WAITING = "{\"refusal\":\"net-isolated-unsupported\",\"at\":\"2026-12-01T10:00:00Z\"}";

    private static VersionRefusal refusal(String host, String version, RefusalReason reason) {
        return VersionRefusal.versionRefusal(HostName.hostName(host).unwrap(), version, reason);
    }

    @Test
    void theRefusalsOfAWaitingRow_surviveEncodeAndDecode() {
        var held = List.of(refusal("h1", "v1", RefusalReason.NET_ISOLATED_UNSUPPORTED), refusal("h2", "v2", RefusalReason.RUN_DEADLINE_OVER_MAX));
        var columns = StateCodec.encode(Waiting.waitingAfterRefusal("net-isolated-unsupported", UtcInstant.fromWire("2026-12-01T10:00:00Z")), held).unwrap();

        assertThat(columns.state()).isEqualTo("WAITING");
        assertThat(StateCodec.refusals(columns.detail()).unwrap()).isEqualTo(held);
        assertThat(StateCodec.decode(columns.state(), columns.detail()).unwrap()).isInstanceOf(Waiting.class);
    }

    @Test
    void aRowStoredBeforeTheRefusalsWereKept_decodesWithNone() {
        assertThat(StateCodec.refusals(OLD_WAITING).unwrap()).isEmpty();
        assertThat(StateCodec.decode("WAITING", OLD_WAITING).unwrap()).isInstanceOf(Waiting.class);
    }

    @Test
    void aReportStoredBeforeTheVersionWasKept_hasNoVersion_soNoRefusalStandsAtItsHostUntilItsNextPoll() {
        var oldReport = "{\"h\":1000,\"free\":1000,\"local_alarms\":[],\"revoked_held\":[]}";
        var stored = HostRows.Raw.raw("host-a", "ACTIVE", 1000, Option.some(1L), Option.some(Instant.now()), Option.none(), Option.some(oldReport), 3)
                                .parsed()
                                .unwrap();

        assertThat(stored.host().agentVersion().isPresent()).isFalse();
        assertThat(refusal("host-a", "v1", RefusalReason.NET_ISOLATED_UNSUPPORTED).standsAt(stored.host())).isFalse();
    }

    @Test
    void aReportWithAVersion_roundTripsItAndTheRefusalStandsOnlyAtThatVersion() {
        var report = Report.report(10, 10, List.of(), List.of()).withAgentVersion("v2");
        var json = ProtocolJson.mapper().writeAsString(report).unwrap();
        var stored = HostRows.Raw.raw("host-a", "ACTIVE", 10, Option.some(1L), Option.some(Instant.now()), Option.none(), Option.some(json), 3)
                                .parsed()
                                .unwrap();

        assertThat(refusal("host-a", "v2", RefusalReason.NET_ISOLATED_UNSUPPORTED).standsAt(stored.host())).isTrue();
        assertThat(refusal("host-a", "v1", RefusalReason.NET_ISOLATED_UNSUPPORTED).standsAt(stored.host())).isFalse();
    }

    @Test
    void aTicketRowWrittenByAPoll_readsBackWithItsRefusals() {
        var spec = Spec.parse(RawSpec.rawSpec("pragmaticalabs/temper", "0123456789abcdef0123456789abcdef01234567", "build", List.of("verify"), List.of(), List.of(), Option.none(), 1, false, List.of(), false, "host", Option.some(60)),
                              1L << 36)
                       .unwrap();
        var submitted = UtcInstant.fromWire("2026-12-01T10:00:00Z");
        var submission = Submission.submission(TicketId.fromWire("t00000000001"), spec, 0, submitted, UtcInstant.fromWire("2026-12-02T10:00:00Z"), 1, Option.none(), "source", Option.none());
        var held = List.of(refusal("h1", "v1", RefusalReason.NET_ISOLATED_UNSUPPORTED));
        var written = Ticket.ticket(submission, 1, Waiting.waitingAfterRefusal("net-isolated-unsupported", submitted), held);
        var parameters = TicketRows.updates(List.of(written)).unwrap().getFirst();
        var specJson = ProtocolJson.mapper().writeAsString(spec).unwrap();
        var read = TicketRows.Raw.columns("t00000000001",
                                          specJson,
                                          0,
                                          submitted.value(),
                                          UtcInstant.fromWire("2026-12-02T10:00:00Z").value(),
                                          1,
                                          Option.none(),
                                          "source",
                                          Option.none(),
                                          1,
                                          (String) parameters[0],
                                          Option.some((String) parameters[1]),
                                          "lane")
                                .parsed()
                                .unwrap()
                                .ticket();

        assertThat(read.refusals()).isEqualTo(held);
        assertThat(read).isEqualTo(written);
    }

    @Test
    void aRefusedSealsDetail_survivesEncodeAndDecode_andASealWithoutOneDecodesWithNone() {
        var at = UtcInstant.fromWire("2026-12-01T10:00:00Z");
        var detail = "net-isolated-unsupported@h1/v1; run-deadline-over-max@h2/v2";
        var withDetail = Sealed.sealedWith(Verdict.Refused.refused(RefusalReason.NET_ISOLATED_UNSUPPORTED), at, Option.some(detail));
        var columns = StateCodec.encode(withDetail, List.of()).unwrap();
        var without = StateCodec.encode(Sealed.sealed(Verdict.Cancelled.cancelled(), at), List.of()).unwrap();

        assertThat(StateCodec.decode(columns.state(), columns.detail()).unwrap()).isEqualTo(withDetail);
        assertThat(((Sealed) StateCodec.decode(without.state(), without.detail()).unwrap()).detail().isPresent()).isFalse();
    }
}
