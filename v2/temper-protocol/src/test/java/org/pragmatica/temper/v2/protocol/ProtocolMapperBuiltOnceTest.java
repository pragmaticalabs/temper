package org.pragmatica.temper.v2.protocol;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;

import static org.assertj.core.api.Assertions.assertThat;

/// #394: the mapper keeps the deserializers it has introspected, so it is built once. A caller that decodes rows asks for it per row
/// (`TicketRows`, `StateCodec`): a mapper built per call costs about 0.4 ms of each decoded ticket and makes a poll slower the longer the
/// queue is, up to its scan cap. The pin is by identity, the count of mappers built, not by time.
class ProtocolMapperBuiltOnceTest {
    @Test
    void mapper_askedForTwice_isTheSameInstance() {
        assertThat(ProtocolJson.mapper()).isSameAs(ProtocolJson.mapper());
    }
}
