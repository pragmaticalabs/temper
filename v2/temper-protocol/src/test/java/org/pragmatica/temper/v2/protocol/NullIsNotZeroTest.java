package org.pragmatica.temper.v2.protocol;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.json.JsonMapper;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;

/// C-S11-FINAL: a null for a primitive is refused on fields where the default would be a valid value, so the null cannot pass
/// as 0 or false. Where a spec refuses 0 (`repeat`) the constructor refuses the read anyway and the refusal proves nothing about
/// the mapper; here a zero is valid (`WindowDeltas` counters and flags of a quiet window, and `pinned_residue`: "zero is a host
/// with none"), so only `FAIL_ON_NULL_FOR_PRIMITIVES` stands between the null and a read. The control reads the zero itself.
class NullIsNotZeroTest {
    private static final JsonMapper MAPPER = ProtocolJson.mapper();
    private static final ObjectMapper TREES = tools.jackson.databind.json.JsonMapper.shared();
    private static final TicketId ID = TicketId.ticketId("t1").unwrap();

    private static PollBody idlePoll() {
        return new PollBody(7, "agent-1", "sha256:terms", 8L << 30, 4L << 30, 0L, 1L << 30, 1L << 20,
                            PollBody.Partitions.partitions(1, 2, 3), List.of(), List.of(),
                            List.of(), List.of(), List.of(), List.of());
    }

    /// The keys of `sample` that are primitive components holding zero or false.
    private static List<String> zeroKeys(Object sample, ObjectNode tree) {
        var keys = new ArrayList<String>();
        for (var component : sample.getClass().getRecordComponents()) {
            var key = Arrays.stream(tree.propertyNames().toArray(String[]::new))
                            .filter(name -> name.replace("_", "").equalsIgnoreCase(component.getName()))
                            .findFirst();
            var zero = key.isPresent() && (tree.get(key.get()).isNumber() && tree.get(key.get()).asLong() == 0 || tree.get(key.get()).isBoolean() && !tree.get(key.get()).asBoolean());
            if (component.getType().isPrimitive() && zero) {
                keys.add(key.get());
            }
        }
        return keys;
    }

    private static List<String> nullsRead(Object sample) {
        var tree = (ObjectNode) TREES.readTree(MAPPER.writeAsString(sample).unwrap());
        var keys = zeroKeys(sample, tree);
        assertThat(keys).as("zero-valued primitive fields of " + sample.getClass().getSimpleName()).isNotEmpty();
        assertThat(MAPPER.readString(tree.toString(), sample.getClass()).isSuccess()).as("control: the zeroes read").isTrue();
        var accepted = new ArrayList<String>();
        for (var key : keys) {
            var hostile = tree.deepCopy();
            hostile.putNull(key);
            if (MAPPER.readString(hostile.toString(), sample.getClass()).isSuccess()) {
                accepted.add(sample.getClass().getSimpleName() + "." + key + " <- null was read");
            }
        }
        return accepted;
    }

    @Test
    void aNullCounterOrFlagOfAQuietWindow_isNotZero() {
        assertThat(nullsRead(WindowDeltas.quiet())).isEmpty();
    }

    @Test
    void aNullPinnedResidue_isNotAHostWithNone() {
        assertThat(nullsRead(idlePoll())).isEmpty();
    }
}
