package org.pragmatica.temper.v2.agent.adapter;

import java.util.Map;

import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.window.ComparisonCgroups.Picked;
import org.pragmatica.temper.v2.agent.window.EventCounts;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonValue;


/// The wire form of the baseline's comparison counters, stated here so `Picked` carries no framework annotation: one JSON object of counters, read back through `Picked`'s private constructor (reflection), so the reader is the
/// one way in besides the picker and no code can call it.
public sealed interface BaselineMixins {
    /// The mixins `BookStores` registers.
    Map<Class<?>, Class<?>> ALL = Map.of(Picked.class, PickedMixin.class, AcceptRecord.class, AcceptRecordMixin.class);

    /// temper#624: only a slot job's `accept.json` has the key.
    abstract class AcceptRecordMixin {
        AcceptRecordMixin() {}

        @JsonInclude(JsonInclude.Include.NON_EMPTY)
        abstract Option<Boolean> slot();
    }

    abstract class PickedMixin {
        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        PickedMixin(Map<String, EventCounts> counters) {}

        @JsonValue
        abstract Map<String, EventCounts> counters();
    }

    record unused() implements BaselineMixins {}
}
