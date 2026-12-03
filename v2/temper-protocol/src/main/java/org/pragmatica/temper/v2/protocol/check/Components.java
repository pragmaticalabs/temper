package org.pragmatica.temper.v2.protocol.check;

import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.StreamSupport;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;


/// The one non-null check of the protocol types, derived from the components of the record itself (never from a hand list of
/// fields): every component of a protocol value is non-null, and so is every element of a collection component. Absence is only
/// ever an `Option`. Each record with a reference component calls it from its canonical constructor, the one path every
/// construction takes (the factories, the JSON read and a direct call alike), after the fields are assigned.
public sealed interface Components {
    Fn1<Cause, List<String>> NULL_COMPONENTS = Causes.forOneValue("A protocol value has a null component: %s");

    static <R extends Record> R nonNull(R value) {
        var type = value.getClass();
        var nulls = Arrays.stream(type.getRecordComponents())
                          .filter(component -> !component.getType()
                                                         .isPrimitive())
                          .filter(component -> holdsNull(value, component))
                          .map(component -> type.getSimpleName() + "." + component.getName())
                          .toList();

        return Verify.ensure(nulls, List::isEmpty, NULL_COMPONENTS)
                     .map(_ -> value)
                     .unwrap();
    }

    private static boolean holdsNull(Record value, RecordComponent component) {
        try {
            var accessor = component.getAccessor();

            accessor.setAccessible(true);
            var held = accessor.invoke(value);

            return held == null || hasNullElement(held);
        } catch (ReflectiveOperationException unreadable) {
            return true;
        }
    }

    private static boolean hasNullElement(Object held) {
        return switch (held) {
            case Map<?, ?> map -> map.keySet().stream().anyMatch(Objects::isNull) || map.values().stream().anyMatch(Objects::isNull);
            case Iterable<?> items -> StreamSupport.stream(items.spliterator(), false).anyMatch(Objects::isNull);
            default -> false;
        };
    }

    record unused() implements Components {}
}
