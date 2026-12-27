package org.pragmatica.temper.v2.protocol;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;
import org.pragmatica.json.JsonMapper;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.MutantOutcome;
import org.pragmatica.temper.v2.protocol.record.MutateBlock;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.spec.Arguments;
import org.pragmatica.temper.v2.protocol.spec.DedupKey;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.spec.Selection;
import org.pragmatica.temper.v2.protocol.link.CertificatePin;
import org.pragmatica.temper.v2.protocol.link.ControllerLink;
import org.pragmatica.temper.v2.protocol.spec.ScriptFile;
import org.pragmatica.temper.v2.protocol.spec.SpecError;
import org.pragmatica.temper.v2.protocol.verdict.CauseTable;
import org.pragmatica.temper.v2.protocol.verdict.NoRuleMatches;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;

/// Round 2, item 1: every component of every protocol type is non-null; absence is only ever an `Option`. Nothing here is a
/// hand list of fields. The types are the records of the package (`ProtocolTypes`), the components are read from each record
/// (`getRecordComponents`), and a record with a reference component and no sample fails the test, so a type or a component
/// added later is swept without anyone editing a test. Two sweeps: the canonical constructor, with each component null in
/// turn (every construction path ends there), and the JSON read, with a JSON null at every path of every sample.
class ComponentsNonNullTest {
    private static final JsonMapper MAPPER = ProtocolJson.mapper();
    private static final TicketId ID = TicketId.ticketId("t00000000001").unwrap();

    private static final CertificatePin PIN = CertificatePin.certificatePin("a".repeat(64)).unwrap();

    /// Records exempt from the invariant, with the reason; the only one is the raw input that `Spec.parse` validates.
    private static final Map<Class<?>, String> EXEMPT = Map.of(RawSpec.class, "the unvalidated input form: Spec.parse refuses a missing part as Malformed");

    /// Records that never cross the wire (`ProtocolWireRoundTripTest.NOT_WIRE`) and so have no sample there.
    private static Map<Class<?>, List<Object>> inProcessSamples() {
        var samples = new LinkedHashMap<Class<?>, List<Object>>();
        samples.put(DedupKey.class, List.of(new DedupKey("o/r", "sha", "spec", "agent")));
        samples.put(Selection.class, List.of(new Selection(Option.some("A#b"), Option.none())));
        samples.put(SpecError.Refused.class, List.of(new SpecError.Refused(RefusalReason.RAW_SELECTOR, "refused")));
        samples.put(ScriptFile.Unusable.class, List.of(new ScriptFile.Unusable(ScriptFile.Problem.ABSENT, "ops/x.sh", "message")));
        samples.put(SpecError.Malformed.class, List.of(new SpecError.Malformed("field", "reason", "message")));
        samples.put(NoRuleMatches.class, List.of(new NoRuleMatches(ID, "no rule")));
        samples.put(VerdictRules.Rule.class, List.of(new VerdictRules.Rule(1, ticket -> Option.none())));
        samples.put(VerdictRules.Match.class, List.of(new VerdictRules.Match(1, Verdict.Passed.passed())));
        samples.put(MutateBlock.MutateStatus.Complete.class, List.of(new MutateBlock.MutateStatus.Complete(List.of(MutateBlock.MutantRow.mutantRow("m1", MutantOutcome.RED)))));
        samples.put(MutateBlock.MutateStatus.Incomplete.class, List.of(new MutateBlock.MutateStatus.Incomplete(1, List.of(MutateBlock.MutantRow.mutantRow("m1", MutantOutcome.RED)))));
        samples.put(Arguments.class, List.of(Arguments.arguments(List.of("clean", "-Dx=1", "verify"))));
        samples.put(Arguments.Applied.class, List.of(Arguments.Applied.applied(Arguments.MavenOption.PROJECTS, Option.some("m"), 2)));
        samples.put(Arguments.Definition.class, List.of(Arguments.Definition.definition("x")));
        samples.put(CertificatePin.class, List.of(PIN));
        samples.put(ControllerLink.class, List.of(ControllerLink.controllerLink("https://10.0.0.1:8443", Option.some(PIN.sha256())).unwrap()));
        samples.put(CauseTable.Row.class, List.of(new CauseTable.Row(1, (ticket, verdict) -> Option.none())));
        return samples;
    }

    private static Map<Class<?>, List<Object>> allSamples() {
        var samples = new LinkedHashMap<>(ProtocolWireRoundTripTest.samples());
        samples.putAll(inProcessSamples());
        return samples;
    }

    private static boolean hasReferenceComponent(Class<?> type) {
        return type.isRecord() && Arrays.stream(type.getRecordComponents()).anyMatch(component -> !component.getType().isPrimitive());
    }

    @Test
    void everyRecordWithAReferenceComponent_hasASample() {
        // control: the enumeration found the package (an empty list would pass the check below for nothing)
        assertThat(ProtocolTypes.all()).contains(TicketRecord.class, Verdict.Passed.class, VerdictRules.Rule.class);
        var samples = allSamples();
        var missing = new TreeSet<String>();
        for (var type : ProtocolTypes.all()) {
            if (hasReferenceComponent(type) && !samples.containsKey(type) && !EXEMPT.containsKey(type)) {
                missing.add(type.getName());
            }
        }
        assertThat(missing).as("%s", ProtocolTypes.addSampleFor(missing, "ComponentsNonNullTest.inProcessSamples or ProtocolWireRoundTripTest.samples")).isEmpty();
    }

    /// The canonical constructor is the one path every construction ends in (the factories, the JSON read, a direct call):
    /// a null in any reference component must be refused there, whatever the component is.
    @Test
    void aNullInAnyComponent_isRefusedByTheCanonicalConstructor() throws Exception {
        var accepted = new ArrayList<String>();
        var probes = 0;
        for (var entry : allSamples().entrySet()) {
            if (EXEMPT.containsKey(entry.getKey())) {
                continue;
            }
            for (var sample : entry.getValue()) {
                probes += Arrays.stream(sample.getClass().getRecordComponents()).filter(component -> !component.getType().isPrimitive()).count();
                accepted.addAll(nullAccepted(sample));
            }
        }
        // control: the sweep reached the components (a sweep over nothing is green)
        assertThat(probes).isGreaterThan(100);
        assertThat(accepted).as("%s constructed values with a null component, of %s probes", accepted.size(), probes).isEmpty();
    }

    /// The instrument can go red: a record that does not check is reported, one that does is not.
    @Test
    void theSweep_reportsARecordThatAcceptsANullComponent() throws Exception {
        record Leaky(String name, int count) {}
        record Checked(String name, int count) {
            Checked {
                java.util.Objects.requireNonNull(name);
            }
        }

        assertThat(nullAccepted(new Leaky("a", 1))).containsExactly("Leaky.name");
        assertThat(nullAccepted(new Checked("a", 1))).isEmpty();
    }

    /// Every component of the sample, null in turn; the labels of those the canonical constructor accepted.
    private static List<String> nullAccepted(Object sample) throws Exception {
        var type = sample.getClass();
        var components = type.getRecordComponents();
        var constructor = type.getDeclaredConstructor(Arrays.stream(components).map(RecordComponent::getType).toArray(Class<?>[]::new));
        constructor.setAccessible(true);
        var accepted = new ArrayList<String>();
        for (var index = 0; index < components.length; index++) {
            if (components[index].getType().isPrimitive()) {
                continue;
            }
            var values = new Object[components.length];
            for (var other = 0; other < components.length; other++) {
                var accessor = components[other].getAccessor();
                accessor.setAccessible(true);
                values[other] = accessor.invoke(sample);
            }
            values[index] = null;
            try {
                constructor.newInstance(values);
                accepted.add(type.getSimpleName() + "." + components[index].getName());
            } catch (InvocationTargetException refused) {
                // refused: the wanted outcome
            }
        }
        return accepted;
    }

    /// The JSON read: a JSON null at every path of every sample's JSON is a typed Failure, or a value with no null component
    /// (an `Option` read as none). Never an escaped exception, never a constructed value with a null component.
    @Test
    void aJsonNullAtEveryPath_isRefusedOrHoldsNoNullComponent() throws Exception {
        var escaped = new ArrayList<String>();
        var nullComponents = new ArrayList<String>();
        var attempts = 0;
        for (var entry : allSamples().entrySet()) {
            var type = ProtocolWireRoundTripTest.declared(entry.getKey());
            if (EXEMPT.containsKey(entry.getKey()) || !ProtocolWireRoundTripTest.isWireValue(entry.getKey())) {
                continue;
            }
            for (var value : entry.getValue()) {
                var tree = MAPPER.readString(MAPPER.writeAsString(value).unwrap(), Object.class).unwrap();
                var paths = new ArrayList<List<Object>>();
                collect(tree, List.of(), paths);
                for (var path : paths) {
                    var mutated = MAPPER.writeAsString(withNull(tree, path, 0)).unwrap();
                    attempts++;
                    try {
                        var read = MAPPER.readString(mutated, type);
                        if (read.isSuccess()) {
                            var found = nullComponent(read.unwrap(), "");
                            if (found != null) {
                                nullComponents.add(type.getSimpleName() + " " + path + " -> null component " + found);
                            }
                        }
                    } catch (Throwable thrown) {
                        escaped.add(type.getSimpleName() + " " + path + " -> " + thrown.getClass().getSimpleName());
                    }
                }
            }
        }
        // control: the sweep made reads (a sweep over nothing is green)
        assertThat(attempts).isGreaterThan(300);
        assertThat(escaped).as("exceptions that escaped the JSON read").isEmpty();
        assertThat(nullComponents).as("%s values constructed with a null component, of %s reads", nullComponents.size(), attempts).isEmpty();
    }

    private static void collect(Object node, List<Object> prefix, List<List<Object>> out) {
        if (node instanceof Map<?, ?> map) {
            for (var key : map.keySet()) {
                var next = new ArrayList<>(prefix);
                next.add(key);
                out.add(next);
                collect(map.get(key), next, out);
            }
        } else if (node instanceof List<?> list) {
            for (var index = 0; index < list.size(); index++) {
                var next = new ArrayList<>(prefix);
                next.add(index);
                out.add(next);
                collect(list.get(index), next, out);
            }
        }
    }

    private static Object withNull(Object node, List<Object> path, int depth) {
        if (depth == path.size()) {
            return null;
        }
        if (node instanceof Map<?, ?> map) {
            var copy = new LinkedHashMap<Object, Object>();
            for (var entry : map.entrySet()) {
                copy.put(entry.getKey(), entry.getKey().equals(path.get(depth)) ? withNull(entry.getValue(), path, depth + 1) : entry.getValue());
            }
            return copy;
        }
        var list = (List<?>) node;
        var copy = new ArrayList<Object>(list);
        var index = (Integer) path.get(depth);
        copy.set(index, withNull(list.get(index), path, depth + 1));
        return copy;
    }

    /// The path of the first null reachable through record components and collection elements, or null when there is none.
    private static String nullComponent(Object value, String at) throws Exception {
        if (value == null) {
            return at;
        }
        if (value instanceof Record record) {
            for (var component : record.getClass().getRecordComponents()) {
                var accessor = component.getAccessor();
                accessor.setAccessible(true);
                var found = nullComponent(accessor.invoke(record), at + "." + component.getName());
                if (found != null) {
                    return found;
                }
            }
        } else if (value instanceof Iterable<?> items) {
            for (var item : items) {
                var found = nullComponent(item, at + "[]");
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
