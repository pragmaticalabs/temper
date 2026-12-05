package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.json.JsonMapper;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;

/// S1.1 (G3): `pinned_residue` is a byte count (D762: "free = H - book and pinned_residue in every poll"), not a list of paths:
/// a list is not in the design (the ruling: an operator who needs paths later is a design amendment). A negative count is no
/// residue and is refused on every way in, the canonical constructor and the JSON read; zero is a host with none.
class PinnedResidueIsBytesTest {
    private static final JsonMapper MAPPER = ProtocolJson.mapper();
    private static final TicketId ID = TicketId.ticketId("t00000000001").unwrap();

    private static PollBody poll(long pinnedResidue) {
        return new PollBody(7, "agent-1", "sha256:terms", 8L << 30, 4L << 30, pinnedResidue, 1L << 30, 1L << 20,
                            PollBody.Partitions.partitions(1, 2, 3), List.of(PollBody.Accepted.accepted(ID, 5)), List.of(ID),
                            List.of(PollBody.Refused.refused(ID, "raw-selector")), List.of(ID), List.of(PollBody.Sealed.sealed(ID, "sha256:rec")),
                            List.of("disk-low"));
    }

    private static Probe.Attempt rebuilt(long pinnedResidue) {
        var sample = poll(1);
        var components = PollBody.class.getRecordComponents();
        var args = new Object[components.length];
        try {
            for (var i = 0; i < components.length; i++) {
                args[i] = components[i].getName().equals("pinnedResidue") ? (Object) pinnedResidue : components[i].getAccessor().invoke(sample);
            }
        } catch (ReflectiveOperationException failed) {
            throw new AssertionError(failed);
        }
        return Probe.canonical(PollBody.class, args);
    }

    private static Object read(String json) {
        return MAPPER.readString(json, PollBody.class).fold(cause -> (Object) "READ-FAILED", found -> found);
    }

    @Test
    void theResidue_isTheByteCountGiven() {
        assertThat(poll(3L << 20).pinnedResidue()).isEqualTo(3L << 20);
        assertThat(poll(0).pinnedResidue()).as("none pinned").isZero();
    }

    @Test
    void aNegativeCount_isRefusedByTheCanonicalConstructor() {
        assertThat(rebuilt(0).outcome()).as("control: zero").isEqualTo(Probe.Outcome.BUILT);
        assertThat(rebuilt(1L << 40).outcome()).as("control: a large count").isEqualTo(Probe.Outcome.BUILT);
        assertThat(rebuilt(-1).outcome()).as("-1").isNotEqualTo(Probe.Outcome.BUILT);
        assertThat(rebuilt(Long.MIN_VALUE).outcome()).as("MIN_VALUE").isNotEqualTo(Probe.Outcome.BUILT);
    }

    @Test
    void theJsonRead_refusesANegativeCountAndTheOldPathList() {
        var valid = MAPPER.writeAsString(poll(3L << 20)).unwrap();
        assertThat(valid).contains("\"pinned_residue\":3145728");
        assertThat(read(valid)).as("control").isEqualTo(poll(3L << 20));
        assertThat(read(valid.replace("\"pinned_residue\":3145728", "\"pinned_residue\":-1"))).as("negative").isEqualTo("READ-FAILED");
        assertThat(read(valid.replace("\"pinned_residue\":3145728", "\"pinned_residue\":[\"residue/a\"]"))).as("path list").isEqualTo("READ-FAILED");
    }
}
