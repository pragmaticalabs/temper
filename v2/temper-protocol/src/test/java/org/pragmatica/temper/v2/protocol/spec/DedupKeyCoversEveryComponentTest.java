package org.pragmatica.temper.v2.protocol.spec;

import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;

import static org.assertj.core.api.Assertions.assertThat;

/// VR8 keys dedup on the normalised spec, so the key is derived from every component of `Spec` (C-S11-ACCEPT). The enforcer
/// reads the components off the record by reflection, never from a hand list: for each one it builds the spec that differs
/// in that component alone and requires a different key. A component added to `Spec` has no alternative here and fails the
/// test until one is written, so no future field can be left out of the key. `mutantIds` can differ only between mutate
/// specs and `kind` only between non-mutate ones (the constructor refuses the rest), hence two baselines.
class DedupKeyCoversEveryComponentTest {
    private static final String SHA = "0123456789abcdef0123456789abcdef01234567";
    private static final Map<String, Object> ALTERNATIVES = Map.ofEntries(Map.entry("repo", "other/repo"),
                                                                          Map.entry("sha", "fedcba9876543210fedcba9876543210fedcba98"),
                                                                          Map.entry("kind", JobKind.EXEC),
                                                                          Map.entry("args", List.of("package")),
                                                                          Map.entry("tests", List.of("FooTest")),
                                                                          Map.entry("its", List.of("FooIT")),
                                                                          Map.entry("memGiB", Option.some(2)),
                                                                          Map.entry("repeat", 2),
                                                                          Map.entry("fresh", true),
                                                                          Map.entry("mutantIds", List.of("m2")),
                                                                          Map.entry("exclusive", true),
                                                                          Map.entry("net", NetMode.ISOLATED),
                                                                          Map.entry("runDeadlineSeconds", Option.some(900)),
                                                                          Map.entry("bootstrap", Option.some(List.of("jbct/jbct-maven-plugin"))));

    private static Spec baseline(JobKind kind, List<String> mutantIds) {
        return Spec.spec("pragmaticalabs/temper", SHA, kind, List.of("verify"), List.of(), List.of(), Option.none(), 1, false, mutantIds, false, NetMode.HOST, Option.none())
                   .unwrap();
    }

    @Test
    void changingAnyOneComponent_changesTheKey() {
        var names = Arrays.stream(Spec.class.getRecordComponents()).map(component -> component.getName()).toList();
        var unknown = names.stream().filter(name -> !ALTERNATIVES.containsKey(name)).toList();
        assertThat(unknown).as("a Spec component with no alternative here: add one, and make the key read it").isEmpty();

        var covered = new TreeSet<String>();
        var failures = new ArrayList<String>();
        for (var base : List.of(baseline(JobKind.BUILD, List.of()), baseline(JobKind.MUTATE, List.of("m1")))) {
            for (var name : names) {
                var variant = withComponent(base, name, ALTERNATIVES.get(name));
                if (variant.isPresent()) {
                    covered.add(name);
                    if (DedupKey.dedupKey(base, "v1", Option.none()).equals(DedupKey.dedupKey(variant.get(), "v1", Option.none()))) {
                        failures.add(base.kind() + " base, component " + name + " changed and the key did not");
                    }
                }
            }
        }
        assertThat(failures).isEmpty();
        assertThat(covered).as("components for which some baseline admits a spec differing in that one alone").containsExactlyInAnyOrderElementsOf(names);
    }

    @Test
    void twoMutateSpecsDifferingOnlyInMutantIds_haveDifferentKeys() {
        assertThat(DedupKey.dedupKey(baseline(JobKind.MUTATE, List.of("m1")), "v1", Option.none())).isNotEqualTo(DedupKey.dedupKey(baseline(JobKind.MUTATE, List.of("m2")), "v1", Option.none()));
    }

    @Test
    void twoSpecsDifferingOnlyInRepeat_haveDifferentKeys() {
        var once = baseline(JobKind.BUILD, List.of());
        var twice = withComponent(once, "repeat", 2).orElseThrow();

        assertThat(DedupKey.dedupKey(once, "v1", Option.none())).isNotEqualTo(DedupKey.dedupKey(twice, "v1", Option.none()));
    }

    /// The same selection in another order is the same spec: the lists that are sets are keyed as sets.
    @Test
    void theOrderOfAMutantIdSet_isNotMeaning() {
        assertThat(DedupKey.dedupKey(baseline(JobKind.MUTATE, List.of("m1", "m2")), "v1", Option.none())).isEqualTo(DedupKey.dedupKey(baseline(JobKind.MUTATE, List.of("m2", "m1")), "v1", Option.none()));
    }

    /// The spec with `name` replaced, or empty when the constructor refuses it (the combination is no spec).
    private static Optional<Spec> withComponent(Spec base, String name, Object value) {
        var components = Spec.class.getRecordComponents();
        var args = new Object[components.length];
        var types = new Class<?>[components.length];
        try {
            for (var i = 0; i < components.length; i++) {
                types[i] = components[i].getType();
                args[i] = components[i].getName().equals(name) ? value : components[i].getAccessor().invoke(base);
                assertThat(!components[i].getName().equals(name) || !value.equals(components[i].getAccessor().invoke(base))).as("the alternative for " + name + " differs from the baseline").isTrue();
            }
            return Optional.of(Spec.class.getConstructor(types).newInstance(args));
        } catch (InvocationTargetException refused) {
            return Optional.empty();
        } catch (ReflectiveOperationException broken) {
            throw new IllegalStateException(broken);
        }
    }
}
