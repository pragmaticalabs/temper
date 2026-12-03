package org.pragmatica.temper.v2.protocol;

import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;

import org.junit.jupiter.api.Test;
import org.pragmatica.json.JsonMapper;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;

/// C-S11-ACCEPT: every protocol number and boolean is read strictly, for the whole protocol and not only the fields S1.1 added:
/// no float for an integer, no string for a number or a boolean, no number for a boolean, no number or boolean for a string,
/// no null for a primitive, and no integer outside its type's range. The paths are not a hand list: they are the number and boolean fields of every sample of
/// `ProtocolWireRoundTripTest.samples()` (the enumeration of the protocol's wire types), so a numeric field added to any type
/// is swept the day its sample exists. The mapper configuration (`ProtocolJson`) is the one place that decides it.
class StrictReadsTest {
    private static final JsonMapper MAPPER = ProtocolJson.mapper();
    private static final ObjectMapper TREES = tools.jackson.databind.json.JsonMapper.shared();

    /// One scalar of a sample's JSON: a top-level property (`element` is -1) or the first element of a top-level array of strings.
    /// `component` is the record component the key names, or null for a key that is no component (a type id).
    private record Leaf(Class<?> type, ObjectNode tree, String key, int element, JsonNode value, RecordComponent component) {
        String where() {
            return type.getSimpleName() + "." + key + (element < 0 ? "" : "[" + element + "]");
        }

        boolean integral() {
            return value.isIntegralNumber();
        }

        boolean bool() {
            return value.isBoolean();
        }

        boolean text() {
            return value.isTextual();
        }

        boolean primitive() {
            return component != null && component.getType().isPrimitive();
        }

        boolean intTyped() {
            return component != null
                   && (component.getType() == int.class || component.getType() == Integer.class
                       || component.getGenericType().getTypeName().equals("org.pragmatica.lang.Option<java.lang.Integer>"));
        }

        ObjectNode with(String json) {
            var copy = tree.deepCopy();
            var hostile = TREES.readTree(json);
            if (element < 0) {
                copy.replace(key, hostile);
            } else {
                ((ArrayNode) copy.get(key)).set(element, hostile);
            }
            return copy;
        }
    }

    private static List<Leaf> leaves() {
        var leaves = new ArrayList<Leaf>();
        for (var entry : ProtocolWireRoundTripTest.samples().entrySet()) {
            for (var sample : entry.getValue()) {
                var tree = TREES.readTree(MAPPER.writeAsString(sample).unwrap());
                if (tree instanceof ObjectNode object) {
                    for (var property : object.properties()) {
                        var value = property.getValue();
                        var component = componentOf(entry.getKey(), property.getKey());
                        if (value.isNumber() || value.isBoolean() || value.isTextual()) {
                            leaves.add(new Leaf(entry.getKey(), object, property.getKey(), -1, value, component));
                        } else if (value.isArray() && value.size() > 0 && value.get(0).isTextual()) {
                            leaves.add(new Leaf(entry.getKey(), object, property.getKey(), 0, value.get(0), component));
                        }
                    }
                }
            }
        }
        return leaves;
    }

    /// The component a JSON key names, wherever the key is the snake_case of it or a design-named override (`H`); null for a key
    /// that names none (the `kind` type id of an exit).
    private static RecordComponent componentOf(Class<?> type, String key) {
        return Arrays.stream(type.getRecordComponents())
                     .filter(component -> component.getName().equalsIgnoreCase(key.replace("_", "")))
                     .findFirst()
                     .orElse(null);
    }

    private static List<String> accepted(List<Leaf> applicable, Function<Leaf, String> hostile) {
        var accepted = new ArrayList<String>();
        for (var leaf : applicable) {
            var control = MAPPER.readString(leaf.tree().toString(), ProtocolWireRoundTripTest.declared(leaf.type()));
            if (control.isFailure()) {
                accepted.add(leaf.where() + ": the unmodified sample does not read, the sweep proves nothing");
                continue;
            }
            var read = MAPPER.readString(leaf.with(hostile.apply(leaf)).toString(), ProtocolWireRoundTripTest.declared(leaf.type()));
            if (read.isSuccess()) {
                accepted.add(leaf.where() + " <- " + hostile.apply(leaf) + " was read as " + read.unwrap());
            }
        }
        return accepted;
    }

    private static List<Leaf> leavesWhere(Predicate<Leaf> filter) {
        return leaves().stream().filter(filter).toList();
    }

    @Test
    void theSweepFindsTheNumbersAndBooleansOfTheProtocol() {
        var found = leaves().stream().map(Leaf::where).toList();
        assertThat(found).contains("Spec.repeat", "Spec.run_deadline_seconds", "Spec.fresh", "Spec.exclusive", "PollBody.pinned_residue", "WindowDeltas.docker_restarted", "Spec.repo", "Spec.args[0]");
        assertThat(leavesWhere(Leaf::intTyped)).as("int-typed paths").isNotEmpty();
    }

    @Test
    void aFloat_isNotAnInteger() {
        var applicable = leavesWhere(Leaf::integral);
        assertThat(accepted(applicable, leaf -> leaf.value().asText() + ".5")).as("a fraction").isEmpty();
        assertThat(accepted(applicable, leaf -> leaf.value().asText() + ".0")).as("a whole float").isEmpty();
    }

    @Test
    void aString_isNotANumber() {
        assertThat(accepted(leavesWhere(Leaf::integral), leaf -> "\"" + leaf.value().asText() + "\"")).isEmpty();
    }

    @Test
    void aString_isNotABoolean() {
        assertThat(accepted(leavesWhere(Leaf::bool), leaf -> "\"" + leaf.value().asText() + "\"")).isEmpty();
    }

    @Test
    void aNumber_isNotABoolean() {
        assertThat(accepted(leavesWhere(Leaf::bool), leaf -> leaf.value().asBoolean() ? "1" : "0")).isEmpty();
    }

    @Test
    void anIntegerAboveInt_isRefusedWhereTheTypeIsInt() {
        assertThat(accepted(leavesWhere(Leaf::intTyped), leaf -> "2147483648")).isEmpty();
        assertThat(accepted(leavesWhere(Leaf::intTyped), leaf -> "-2147483649")).isEmpty();
    }

    @Test
    void anIntegerAboveLong_isRefusedEverywhere() {
        assertThat(accepted(leavesWhere(Leaf::integral), leaf -> "9223372036854775808")).isEmpty();
        assertThat(accepted(leavesWhere(Leaf::integral), leaf -> "-9223372036854775809")).isEmpty();
    }

    @Test
    void aNull_isNotAPrimitive() {
        assertThat(leavesWhere(Leaf::primitive)).as("primitive paths").isNotEmpty();
        assertThat(accepted(leavesWhere(Leaf::primitive), leaf -> "null")).isEmpty();
    }

    @Test
    void aNumber_isNotAString() {
        assertThat(accepted(leavesWhere(Leaf::text), leaf -> "5")).as("an integer").isEmpty();
        assertThat(accepted(leavesWhere(Leaf::text), leaf -> "5.5")).as("a float").isEmpty();
    }

    @Test
    void aBoolean_isNotAString() {
        assertThat(accepted(leavesWhere(Leaf::text), leaf -> "true")).isEmpty();
    }
}
