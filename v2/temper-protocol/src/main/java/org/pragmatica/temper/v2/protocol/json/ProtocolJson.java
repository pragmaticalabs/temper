package org.pragmatica.temper.v2.protocol.json;

import org.pragmatica.json.JsonMapper;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.wire.WireName;

import tools.jackson.databind.PropertyNamingStrategies;


/// The one JSON mapper of the protocol: snake_case names (`artifact_ended_at`), `Option` as the value or absent, the value
/// types of `WireMixins` as strings. Unknown fields are ignored on read (§5.1: fields may be added).
public sealed interface ProtocolJson {
    static JsonMapper mapper() {
        return JsonMapper.jsonMapper()
                         .withPragmaticaTypes()
                         .configure(builder -> builder.propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                                                      .addMixIn(WireName.class, WireMixins.WireNameMixin.class)
                                                      .addMixIn(UtcInstant.class, WireMixins.UtcInstantMixin.class)
                                                      .addMixIn(TicketId.class, WireMixins.TicketIdMixin.class)
                                                      .addMixIn(Verdict.class, WireMixins.VerdictMixin.class)
                                                      .addMixIn(Exit.class, WireMixins.ExitMixin.class)
                                                      .addMixIn(PollBody.class, WireMixins.PollBodyMixin.class)
                                                      .addMixIn(AnswerBody.class, WireMixins.AnswerBodyMixin.class))
                         .build();
    }

    record unused() implements ProtocolJson {}
}
