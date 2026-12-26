package org.pragmatica.temper.v2.protocol.json;

import java.util.Map;

import org.pragmatica.json.JsonMapper;
import org.pragmatica.json.JsonMapper.JsonMapperBuilder;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.wire.WireName;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.cfg.EnumFeature;
import tools.jackson.databind.type.LogicalType;


/// The one JSON mapper of the protocol: snake_case names (`artifact_ended_at`), `Option` as the value or absent, the value
/// types of `WireMixins` as strings. Unknown fields are ignored on read (§5.1: fields may be added). Reads are strict about
/// scalars, for every number and boolean of the protocol (C-S11-ACCEPT): a float is not an integer, a string is not a number or
/// a boolean, a number is not a boolean, a number or a boolean is not a string (an enum's wire name
/// included: a number is no ordinal), and a null is not a primitive.
/// A Jackson integer read still refuses a value outside its type's range.
public sealed interface ProtocolJson {
    /// Built once: a mapper keeps the deserializers it has introspected, and callers ask for it per decoded row (#394).
    JsonMapper SHARED = configured().build();

    static JsonMapper mapper() {
        return SHARED;
    }

    /// The protocol's mapper with a wire form (mixin) added for each of another module's types, so that module's domain types carry no framework annotation: the key is the type, the value its mixin.
    static JsonMapper mapper(Map<Class<?>, Class<?>> mixins) {
        return withMixins(configured(), mixins).build();
    }

    /// `requiredMapper()` with another module's mixins (see `mapper(Map)`).
    static JsonMapper requiredMapper(Map<Class<?>, Class<?>> mixins) {
        return withMixins(configured().configure(builder -> builder.enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)),
                          mixins).build();
    }

    private static JsonMapperBuilder withMixins(JsonMapperBuilder builder, Map<Class<?>, Class<?>> mixins) {
        return builder.configure(configured -> mixins.forEach(configured::addMixIn));
    }

    /// The protocol's mapper for a file whose every creator property is required: a property missing from the text fails the
    /// read, so a missing counter is never read as zero (C-V2-TIERS F1). Not for a record with an absent `Option`, which the
    /// protocol mapper reads from a missing property.
    static JsonMapper requiredMapper() {
        return configured().configure(builder -> builder.enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES))
                         .build();
    }

    private static JsonMapperBuilder configured() {
        return JsonMapper.jsonMapper()
                         .withPragmaticaTypes()
                         .configure(builder -> builder.propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                                                      .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                                                      .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
                                                      .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                                                      .enable(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
                                                      .withCoercionConfig(LogicalType.Textual,
                                                                          config -> config.setCoercion(CoercionInputShape.Integer,
                                                                                                       CoercionAction.Fail)
                                                                                          .setCoercion(CoercionInputShape.Float,
                                                                                                       CoercionAction.Fail)
                                                                                          .setCoercion(CoercionInputShape.Boolean,
                                                                                                       CoercionAction.Fail))
                                                      .addMixIn(WireName.class, WireMixins.WireNameMixin.class)
                                                      .addMixIn(UtcInstant.class, WireMixins.UtcInstantMixin.class)
                                                      .addMixIn(TicketId.class, WireMixins.TicketIdMixin.class)
                                                      .addMixIn(Counts.PluginCount.class,
                                                                WireMixins.PluginCountMixin.class)
                                                      .addMixIn(Verdict.class, WireMixins.VerdictMixin.class)
                                                      .addMixIn(Exit.class, WireMixins.ExitMixin.class)
                                                      .addMixIn(Spec.class, WireMixins.BootstrapMixin.class)
                                                      .addMixIn(RawSpec.class, WireMixins.BootstrapMixin.class)
                                                      .addMixIn(PollBody.class, WireMixins.PollBodyMixin.class)
                                                      .addMixIn(AnswerBody.class, WireMixins.AnswerBodyMixin.class)
                                                      .addMixIn(AnswerBody.Offer.class, WireMixins.OfferMixin.class));
    }

    record unused() implements ProtocolJson {}
}
