package org.pragmatica.temper.v2.protocol;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Map;

import org.pragmatica.lang.Result;

/// Test instrument: tries every public way to a value of a protocol type without naming a signature at compile time, so the
/// same test holds whether a fix makes a canonical constructor private, makes it validating, or makes a factory return a
/// `Result`. BUILT is the only outcome that hands out a value; ABSENT is a path that does not exist (a private constructor).
final class Probe {
    enum Outcome {
        BUILT, REFUSED, THREW, ABSENT
    }

    record Attempt(Outcome outcome, Object value, Throwable thrown) {}

    private static final Map<Class<?>, Class<?>> WRAPPERS = Map.of(int.class, Integer.class, long.class, Long.class, boolean.class, Boolean.class);

    private Probe() {}

    /// The public canonical constructor of a record, applied to `args`.
    static Attempt canonical(Class<?> type, Object... args) {
        var types = Arrays.stream(type.getRecordComponents()).map(component -> component.getType()).toArray(Class<?>[]::new);
        try {
            var constructor = type.getConstructor(types);
            return new Attempt(Outcome.BUILT, constructor.newInstance(args), null);
        } catch (NoSuchMethodException | IllegalAccessException absent) {
            return new Attempt(Outcome.ABSENT, null, absent);
        } catch (InvocationTargetException failed) {
            return new Attempt(Outcome.THREW, null, failed.getCause());
        } catch (InstantiationException | IllegalArgumentException wrong) {
            return new Attempt(Outcome.THREW, null, wrong);
        }
    }

    /// The public static method `name` of `type` whose parameters take `args`; a typed failure is REFUSED, a plain return is BUILT.
    static Attempt factory(Class<?> type, String name, Object... args) {
        var method = Arrays.stream(type.getMethods())
                           .filter(candidate -> candidate.getName().equals(name) && Modifier.isStatic(candidate.getModifiers()))
                           .filter(candidate -> accepts(candidate.getParameterTypes(), args))
                           .findFirst()
                           .orElseThrow(() -> new AssertionError("no public static " + type.getSimpleName() + "." + name + " takes " + Arrays.toString(args)));
        try {
            var returned = method.invoke(null, args);
            if (returned instanceof Result<?> result) {
                return result.fold(cause -> new Attempt(Outcome.REFUSED, null, null), value -> new Attempt(Outcome.BUILT, value, null));
            }
            return new Attempt(Outcome.BUILT, returned, null);
        } catch (InvocationTargetException failed) {
            return new Attempt(Outcome.THREW, null, failed.getCause());
        } catch (IllegalAccessException absent) {
            return new Attempt(Outcome.ABSENT, null, absent);
        }
    }

    private static boolean accepts(Class<?>[] parameters, Object[] args) {
        if (parameters.length != args.length) {
            return false;
        }
        for (var i = 0; i < args.length; i++) {
            var parameter = WRAPPERS.getOrDefault(parameters[i], parameters[i]);
            if (args[i] == null ? parameters[i].isPrimitive() : !parameter.isInstance(args[i])) {
                return false;
            }
        }
        return true;
    }
}
