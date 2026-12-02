package org.pragmatica.temper.v2.protocol.json;

import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;


/// The wire form of the value types, stated once here so the domain types carry no framework annotation: an enum with a wire
/// name, a time, a ticket id and a verdict are each one JSON string, and reading one is the type's own parse.
sealed interface WireMixins {
    interface WireNameMixin {
        @JsonValue
        String text();
    }

    abstract class UtcInstantMixin {
        @JsonValue
        abstract String text();

        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        static UtcInstant fromWire(String raw) {
            return UtcInstant.fromWire(raw);
        }
    }

    abstract class TicketIdMixin {
        @JsonValue
        abstract String text();

        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        static TicketId fromWire(String raw) {
            return TicketId.fromWire(raw);
        }
    }

    abstract class VerdictMixin {
        @JsonValue
        abstract String text();

        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        static Verdict fromWire(String text) {
            return Verdict.fromWire(text);
        }
    }

    record unused() implements WireMixins {}
}
