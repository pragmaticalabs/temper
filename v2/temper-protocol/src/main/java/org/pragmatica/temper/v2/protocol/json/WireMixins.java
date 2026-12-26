package org.pragmatica.temper.v2.protocol.json;

import java.util.List;
import java.util.Map;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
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

    /// #414: a plugin count an older agent sealed has no `skipped`; it reads as zero. The three figures are read from the object by name, so the one that is missing
    /// is the only one with a default (`PluginCount.fromWire`). A mixin annotates the target's own method of the same name and parameters, so the target must declare it, as `UtcInstant` and `TicketId` do.
    abstract class PluginCountMixin {
        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        static Counts.PluginCount fromWire(Map<String, Integer> figures) {
            return Counts.PluginCount.fromWire(figures);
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

    /// #379: a spec without a bootstrap writes the wire shape it had before the field existed (no `bootstrap` key), so the stored JSON of such a spec and every reader of it are unchanged; one with a bootstrap writes the module list.
    /// `Spec` and `RawSpec` share it: both name the component `bootstrap`.
    interface BootstrapMixin {
        @JsonInclude(JsonInclude.Include.NON_EMPTY)
        Option<List<String>> bootstrap();
    }

    /// The design names no wire form for an exit (MARKED GUESS): one object whose `kind` is the variant, so no two variants
    /// write the same text (Oom and Timeout both wrote `{}`), and the components follow in the same object.
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "kind")
    @JsonSubTypes({@JsonSubTypes.Type(value = Exit.Exited.class, name = "exited"), @JsonSubTypes.Type(value = Exit.Oom.class, name = "oom"), @JsonSubTypes.Type(value = Exit.Timeout.class, name = "timeout"), @JsonSubTypes.Type(value = Exit.Stopped.class, name = "stopped"), @JsonSubTypes.Type(value = Exit.Refused.class, name = "refused"), @JsonSubTypes.Type(value = Exit.Lost.class, name = "lost")})
    interface ExitMixin {}

    /// The design's key is `H` (design-v2-r13.md section 5.1), not the snake_case of the field.
    abstract class PollBodyMixin {
        @JsonProperty("H")
        abstract long h();

        /// #550: a poll that names no kinds writes the wire shape it had before the field existed.
        @JsonInclude(JsonInclude.Include.NON_EMPTY)
        abstract Option<List<String>> kinds();

        /// #565: as for `kinds`; an empty list is written, since it says the agent holds no mirror.
        @JsonInclude(JsonInclude.Include.NON_EMPTY)
        abstract Option<List<String>> mirrors();

        /// temper#624: stated only while the answer switches the small slot on.
        @JsonInclude(JsonInclude.Include.NON_EMPTY)
        abstract Option<Long> slotFree();
    }

    /// The design's key is `H_ctl_override` (design-v2-r13.md section 5.1).
    abstract class AnswerBodyMixin {
        @JsonProperty("H_ctl_override")
        abstract Option<Long> hCtlOverride();

        /// O-1224: an answer to a host that is not overbooked writes the wire shape it had before the field existed.
        @JsonInclude(JsonInclude.Include.NON_EMPTY)
        abstract Option<Integer> overbookPercent();

        /// temper#624: as for `overbook_percent`.
        @JsonInclude(JsonInclude.Include.NON_EMPTY)
        abstract Option<Boolean> smallSlot();
    }

    /// temper#624: an ordinary offer writes the wire shape it had before the small slot existed.
    interface OfferMixin {
        @JsonInclude(JsonInclude.Include.NON_EMPTY)
        Option<Boolean> slot();
    }

    record unused() implements WireMixins {}
}
