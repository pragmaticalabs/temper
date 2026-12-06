package org.pragmatica.temper.v2.temperd.agents;

import org.pragmatica.json.JsonMapper;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;


/// The one JSON mapper of this module (the protocol's: snake_case, `Option` as the value or absent). The nullable columns of the
/// `tickets` and `hosts` rows are read by the shared row decoders (`temperd.rows`, `Parsing.nullable`), not here.
sealed interface Wire {
    JsonMapper MAPPER = ProtocolJson.mapper();

    record unused() implements Wire {}
}
