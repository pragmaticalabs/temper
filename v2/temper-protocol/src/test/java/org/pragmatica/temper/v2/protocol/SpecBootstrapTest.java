package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.json.JsonMapper;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;

/// #379: the spec carries ONE validated module list (`bootstrap`), absent when `--bootstrap` is. It reads and writes as JSON with and without the field, a spec stored before the field existed still reads, the list is
/// not part of the main run's Maven arguments, and a different list is a different dedup key.
class SpecBootstrapTest {
    private static final JsonMapper MAPPER = ProtocolJson.mapper();
    private static final List<String> MODULES = List.of("jbct/jbct-maven-plugin", "jbct/slice-processor");

    private static RawSpec raw(String kind, Option<List<String>> bootstrap) {
        return RawSpec.rawSpec("pragmaticalabs/pragmatica", Raw.SHA, kind, kind.equals("exec") ? List.of("mvn", "-v") : List.of("-pl", "core", "-am", "verify"), List.of(), List.of(), Option.none(), 1, false, List.of(), false, "host", Option.none(), bootstrap);
    }

    private static Spec parsed(Option<List<String>> bootstrap) {
        return Spec.parse(raw("build", bootstrap), 64 * Raw.GIB).unwrap();
    }

    @Test
    void aSpecWithABootstrapRoundTripsAsJson() {
        var spec = parsed(Option.some(MODULES));
        var json = MAPPER.writeAsString(spec).unwrap();

        assertThat(json).contains("\"bootstrap\":[\"jbct/jbct-maven-plugin\",\"jbct/slice-processor\"]");
        assertThat(MAPPER.readString(json, Spec.class).unwrap()).isEqualTo(spec);
        assertThat(MAPPER.readString(json, Spec.class).unwrap().bootstrap()).isEqualTo(Option.some(MODULES));
    }

    @Test
    void aSpecWithoutABootstrapRoundTripsAndWritesNoModuleList() {
        var spec = parsed(Option.none());
        var json = MAPPER.writeAsString(spec).unwrap();

        assertThat(json).as("the wire shape without a bootstrap is the shape before the field existed").doesNotContain("bootstrap");
        assertThat(MAPPER.readString(json, Spec.class).unwrap()).isEqualTo(spec);
    }

    @Test
    void aSpecStoredBeforeTheFieldExistedStillReads() {
        var json = MAPPER.writeAsString(parsed(Option.some(MODULES))).unwrap();
        var old = ((ObjectNode) tools.jackson.databind.json.JsonMapper.shared().readTree(json)).without("bootstrap").toString();

        assertThat(old).doesNotContain("bootstrap");
        assertThat(MAPPER.readString(old, Spec.class).unwrap().bootstrap()).isEqualTo(Option.none());
    }

    @Test
    void aRawSpecWithoutTheFieldStillReads() {
        var json = MAPPER.writeAsString(raw("build", Option.some(MODULES))).unwrap();
        var old = ((ObjectNode) tools.jackson.databind.json.JsonMapper.shared().readTree(json)).without("bootstrap").toString();

        assertThat(MAPPER.readString(old, RawSpec.class).unwrap().bootstrap()).isEqualTo(Option.none());
        assertThat(MAPPER.readString(json, RawSpec.class).unwrap().bootstrap()).isEqualTo(Option.some(MODULES));
    }

    @Test
    void theBootstrapIsNotPartOfTheMainRunsMavenArguments() {
        var spec = parsed(Option.some(MODULES));

        assertThat(spec.mavenArguments()).containsExactly("-pl", "core", "-am", "verify");
    }

    @Test
    void aBadModuleOrAnEmptyListIsRefusedByTheSpecToo() {
        assertThat(Spec.parse(raw("build", Option.some(List.of("ok", "-pl"))), 64 * Raw.GIB).isFailure()).isTrue();
        assertThat(Spec.parse(raw("build", Option.some(List.of("a:b"))), 64 * Raw.GIB).isFailure()).isTrue();
        assertThat(Spec.parse(raw("build", Option.some(List.of())), 64 * Raw.GIB).isFailure()).isTrue();
    }

    @Test
    void onlyABuildHasABootstrap() {
        assertThat(Spec.parse(raw("exec", Option.some(MODULES)), 64 * Raw.GIB).isFailure()).isTrue();
    }

    @Test
    void aDifferentModuleListIsADifferentDedupKey() {
        var none = parsed(Option.none()).dedupKey("v1", Option.none());
        var one = parsed(Option.some(List.of("a"))).dedupKey("v1", Option.none());
        var other = parsed(Option.some(List.of("b"))).dedupKey("v1", Option.none());

        assertThat(none).isNotEqualTo(one);
        assertThat(one).isNotEqualTo(other);
        assertThat(parsed(Option.some(List.of("b", "a"))).dedupKey("v1", Option.none())).isEqualTo(parsed(Option.some(List.of("a", "b"))).dedupKey("v1", Option.none()));
    }
}
