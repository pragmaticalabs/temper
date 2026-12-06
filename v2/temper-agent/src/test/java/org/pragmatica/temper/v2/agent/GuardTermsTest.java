package org.pragmatica.temper.v2.agent;

import java.lang.reflect.Constructor;
import java.util.List;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.guard.GuardTerms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Every byte count of the guard terms is refused when negative (the reserve guard's clamps assume `overlap >= 0`): the parse
/// is the factory, one case per field, plus the boundary zero, which every field accepts.
class GuardTermsTest {
    private static final long CAP = 8_192_000;
    private static final long RESERVE = 1_000_000;
    private static final long FLOOR = 10_000;

    @Test
    void aNegativeArcCapIsRefused() {
        assertThat(GuardTerms.guardTerms(-1, RESERVE, Option.some(0L), FLOOR, "/work", List.of()).isFailure()).isTrue();
    }

    @Test
    void aNegativeReserveIsRefused() {
        assertThat(GuardTerms.guardTerms(CAP, -1, Option.some(0L), FLOOR, "/work", List.of()).isFailure()).isTrue();
    }

    @Test
    void aNegativeOverlapIsRefused() {
        assertThat(GuardTerms.guardTerms(CAP, RESERVE, Option.some(-1L), FLOOR, "/work", List.of()).isFailure()).isTrue();
    }

    @Test
    void aNegativeDiskFloorIsRefused() {
        assertThat(GuardTerms.guardTerms(CAP, RESERVE, Option.some(0L), -1, "/work", List.of()).isFailure()).isTrue();
    }

    @Test
    void zeroInEveryByteFieldIsAccepted() {
        assertThat(GuardTerms.guardTerms(0, 0, Option.some(0L), 0, "/work", List.of()).isSuccess()).isTrue();
    }

    @Test
    void anUnknownOverlapIsAccepted() {
        assertThat(GuardTerms.guardTerms(CAP, RESERVE, Option.none(), FLOOR, "/work", List.of()).isSuccess()).isTrue();
    }

    @Test
    void theRefusalNamesTheField() {
        var refused = GuardTerms.guardTerms(CAP, RESERVE, Option.some(-1L), FLOOR, "/work", List.of());

        String message = refused.fold(cause -> cause.message(), _ -> "accepted");

        assertThat(message).contains("overlap");
    }

    // --- I5: the check lives on the one path every construction takes (the canonical constructor), derived from the components

    @Test
    void aNegativeOverlapIsRefusedAtTheConstructorToo() {
        assertThatThrownBy(() -> new GuardTerms(CAP, RESERVE, Option.some(-1L), FLOOR, "/work", List.of())).hasMessageContaining("overlap");
    }

    @Test
    void aNegativeArcCapIsRefusedAtTheConstructorToo() {
        assertThatThrownBy(() -> new GuardTerms(-1, RESERVE, Option.some(0L), FLOOR, "/work", List.of())).hasMessageContaining("arcCap");
    }

    @Test
    void everyByteComponentIsRefusedWhenNegativeAtTheConstructor() throws ReflectiveOperationException {
        var components = GuardTerms.class.getRecordComponents();
        var constructor = GuardTerms.class.getDeclaredConstructor(Arrays.stream(components).map(RecordComponent::getType).toArray(Class<?>[]::new));
        var probed = new ArrayList<String>();
        var accepted = new ArrayList<String>();

        for (var i = 0; i < components.length; i++) {
            if (!isByteCount(components[i])) {
                continue;
            }
            probed.add(components[i].getName());
            if (constructs(constructor, baseline(components, i))) {
                accepted.add(components[i].getName());
            }
        }
        assertThat(probed).containsExactly("arcCap", "reserve", "overlap", "diskFloor");
        assertThat(accepted).as("components that took a negative byte count through the constructor").isEmpty();
    }

    @Test
    void theConstructorStillTakesTheBaseline() {
        assertThat(new GuardTerms(CAP, RESERVE, Option.some(0L), FLOOR, "/work", List.of()).arcCap()).isEqualTo(CAP);
    }

    private static boolean isByteCount(RecordComponent component) {
        return component.getType() == long.class || component.getType() == Option.class;
    }

    private static Object[] baseline(RecordComponent[] components, int negative) {
        var args = new Object[]{CAP, RESERVE, Option.some(0L), FLOOR, "/work", List.of()};

        args[negative] = components[negative].getType() == Option.class ? Option.some(-1L) : (Object) (-1L);
        return args;
    }

    private static boolean constructs(Constructor<GuardTerms> constructor, Object[] args) throws ReflectiveOperationException {
        try {
            constructor.newInstance(args);
            return true;
        } catch (InvocationTargetException refused) {
            return false;
        }
    }
}
