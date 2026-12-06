package org.pragmatica.temper.v2.protocol;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.FindingsAbsent;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// C-SEAL-FINDINGS: the reason a record's findings are absent is one non-blank line of at most 256 bytes, on every way in, and it survives the
/// record's JSON.
class FindingsAbsentTest {
    private static final int BOUND = FindingsAbsent.MAX_REASON_BYTES;

    @Test
    void theNamedReasons_areTheThreeTheAgentWrites() {
        assertThat(FindingsAbsent.noRun().reason()).isEqualTo("no run");
        assertThat(FindingsAbsent.notProduced().reason()).isEqualTo("not produced");
        assertThat(FindingsAbsent.unreadable("x is cut off").reason()).isEqualTo("unreadable: x is cut off");
    }

    @Test
    void aCauseOfAnyShape_isAValidReason_oneLineWithinTheBound() {
        var reason = FindingsAbsent.unreadable("line one\nline two\r\n" + "é".repeat(400)).reason();

        assertThat(reason).startsWith("unreadable: line one line two é").doesNotContain("\n").doesNotContain("\r");
        assertThat(reason.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(BOUND);
        assertThat(FindingsAbsent.findingsAbsent(reason).isSuccess()).isTrue();
    }

    @Test
    void theFactory_refusesABlankReason_andANullOne() {
        assertThat(FindingsAbsent.findingsAbsent("").isFailure()).isTrue();
        assertThat(FindingsAbsent.findingsAbsent(" \n\t ").isFailure()).isTrue();
        assertThat(FindingsAbsent.findingsAbsent(null).isFailure()).isTrue();
    }

    @Test
    void theConstructor_refusesWhatTheFactoryWouldHaveCut() {
        assertThatThrownBy(() -> new FindingsAbsent("")).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> new FindingsAbsent("two\nlines")).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> new FindingsAbsent("x".repeat(BOUND + 1))).isInstanceOf(RuntimeException.class);
        assertThat(new FindingsAbsent("x".repeat(BOUND)).reason()).hasSize(BOUND);
    }

    @Test
    void aRecordWithAbsentFindings_roundTripsThroughItsJson_andOneWithoutDoesNotCarryThem() {
        var mapper = ProtocolJson.mapper();
        var absent = Rec.rec().findingsAbsent("unreadable: reports.xml is cut off").build();

        var text = mapper.writeAsString(absent).unwrap();

        assertThat(text).contains("unreadable: reports.xml is cut off");
        assertThat(mapper.readString(text, TicketRecord.class).unwrap()).isEqualTo(absent);
        assertThat(mapper.writeAsString(Rec.rec().build()).unwrap()).doesNotContain("reports.xml");
    }

    @Test
    void aStoredReasonThatBreaksTheBound_isATypedFailureOnRead_notAnException() {
        var mapper = ProtocolJson.mapper();
        var text = mapper.writeAsString(Rec.rec().findingsAbsent("not produced").build()).unwrap().replace("not produced", "two\\nlines");

        assertThat(mapper.readString(text, TicketRecord.class).isFailure()).isTrue();
    }
}
