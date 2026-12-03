package org.pragmatica.temper.v2.agent.seam;

import java.util.List;
import java.util.stream.IntStream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.check.Components;

import static org.pragmatica.lang.Unit.unit;


/// The one non-negativity check of the agent's byte counts, derived from the components of the record itself (never from a hand
/// list of fields): every `long` component, and the `long` inside an `Option` component, is `>= 0`. `check` takes the values in
/// component order and answers a `Result`. A factory calls it before it constructs, so it refuses with a `Cause`; the canonical
/// constructor calls it too, the one path every construction takes (the factory and a direct call alike), so a direct
/// construction is refused as well, by an exception: the same shape as the protocol's `Components.nonNull`.
public sealed interface ByteCounts {
    /// The refusal: names every negative component.
    record Negative(String components, String message) implements Cause {
        public Negative(String components, String message) {
            this.components = components;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn1<Negative, String> FACTORY = Causes.forOneValue("A byte count cannot be negative: %s",
                                                                        Negative::new);

        public static Negative negative(List<String> components) {
            return FACTORY.apply(String.join(", ", components));
        }
    }

    /// `Unit` when no value is negative. `values` are the record's components in order; a component with no value here
    /// is refused, so a component added to the record and not to the call cannot pass unchecked.
    static Result<Unit> check(Class<? extends Record> type, Object... values) {
        var components = type.getRecordComponents();
        var negatives = IntStream.range(0, components.length)
                                 .filter(index -> index >= values.length || isNegative(values[index]))
                                 .mapToObj(index -> type.getSimpleName() + "." + components[index].getName())
                                 .toList();

        return Verify.ensure(negatives, List::isEmpty, Negative::negative).map(_ -> unit());
    }

    private static boolean isNegative(Object held) {
        return switch (held) {
            case Long count -> Verify.Is.negative(count);
            case Option<?> maybe -> maybe.fold(() -> false, ByteCounts::isNegative);
            case null, default -> false;
        };
    }

    record unused() implements ByteCounts {}
}
