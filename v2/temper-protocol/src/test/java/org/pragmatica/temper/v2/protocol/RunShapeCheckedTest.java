package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.json.JsonMapper;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.NetMode;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.spec.SpecError;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;

/// S1.1 (G2): a spec carries `exclusive` (D402, D774), `net` in {host, isolated} (D1351, D1354) and the run deadline that
/// feeds `RuntimeMaxSec` (D784). The design never says the Offer's `deadline` is that value (it reads as the queue's expiry,
/// D773, D934), so the run deadline is a field of its own: `runDeadlineSeconds`, seconds, optional, positive (MARKED GUESSES:
/// the unit, the absence and the bound; the design names none). The deadline bound is pinned on the two ways a submit makes a `Spec`
/// (`parse`, the typed factory); a missing part is refused on all four, the canonical constructor and the JSON read included (#556).
class RunShapeCheckedTest {
    private static final JsonMapper MAPPER = ProtocolJson.mapper();

    private static RawSpec raw(boolean exclusive, String net, Option<Integer> deadline) {
        return RawSpec.rawSpec("pragmaticalabs/temper", Raw.SHA, "build", List.of("verify"), List.of(), List.of(), none(), 1, false, List.of(),
                               exclusive, net, deadline);
    }

    private static Spec spec(boolean exclusive, String net, Option<Integer> deadline) {
        return Spec.parse(raw(exclusive, net, deadline), 64 * Raw.GIB).unwrap();
    }

    private static boolean malformedField(RawSpec raw, String field) {
        return Spec.parse(raw, 64 * Raw.GIB)
                   .fold(cause -> cause.stream().anyMatch(part -> part instanceof SpecError.Malformed malformed && malformed.field().equals(field)), spec -> false);
    }

    private static boolean built(Probe.Attempt attempt) {
        return attempt.outcome() == Probe.Outcome.BUILT;
    }

    private static Probe.Attempt rebuilt(Spec sample, String component, Object value) {
        var components = Spec.class.getRecordComponents();
        var args = new Object[components.length];
        try {
            for (var i = 0; i < components.length; i++) {
                args[i] = components[i].getName().equals(component) ? value : components[i].getAccessor().invoke(sample);
            }
        } catch (ReflectiveOperationException failed) {
            throw new AssertionError(failed);
        }
        return Probe.canonical(Spec.class, args);
    }

    private static Probe.Attempt viaFactory(NetMode net, Option<Integer> deadline) {
        return Probe.factory(Spec.class, "spec", "pragmaticalabs/temper", Raw.SHA, JobKind.BUILD, List.<String>of("verify"), List.<String>of(), List.<String>of(),
                             Option.<Integer>none(), 1, false, List.<String>of(), false, net, deadline);
    }

    private static Object read(String json) {
        return MAPPER.readString(json, Spec.class).fold(cause -> (Object) "READ-FAILED", found -> found);
    }

    @Test
    void theThreeParts_areCarriedAsGiven() {
        var spec = spec(true, "isolated", some(900));
        assertThat(spec.exclusive()).isTrue();
        assertThat(spec.net()).isEqualTo(NetMode.ISOLATED);
        assertThat(spec.runDeadlineSeconds()).isEqualTo(some(900));
        var plain = spec(false, "host", none());
        assertThat(plain.exclusive()).isFalse();
        assertThat(plain.net()).isEqualTo(NetMode.HOST);
        assertThat(plain.runDeadlineSeconds()).isEqualTo(none());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "Host", "HOST", "isolated ", " host", "bridge", "none", "host|isolated"})
    void anUnknownNet_isMalformed(String net) {
        assertThat(malformedField(raw(false, net, none()), "net")).as("'" + net + "'").isTrue();
    }

    @Test
    void bothKnownNets_parse() {
        assertThat(Spec.parse(raw(false, "host", none()), 64 * Raw.GIB).isSuccess()).isTrue();
        assertThat(Spec.parse(raw(false, "isolated", none()), 64 * Raw.GIB).isSuccess()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, -900, Integer.MIN_VALUE})
    void aRunDeadlineBelowOne_isMalformed(int seconds) {
        assertThat(malformedField(raw(false, "host", some(seconds)), "runDeadlineSeconds")).as("seconds " + seconds).isTrue();
    }

    @Test
    void aPositiveRunDeadline_parses() {
        assertThat(Spec.parse(raw(false, "host", some(1)), 64 * Raw.GIB).isSuccess()).isTrue();
        assertThat(Spec.parse(raw(false, "host", some(Integer.MAX_VALUE)), 64 * Raw.GIB).isSuccess()).isTrue();
    }

    @Test
    void aNullNetOrDeadline_isMalformedNotAnException() {
        assertThat(Spec.parse(raw(false, null, none()), 64 * Raw.GIB).isFailure()).isTrue();
        assertThat(Spec.parse(raw(false, "host", null), 64 * Raw.GIB).isFailure()).isTrue();
    }

    /// #556: the deadline rule is a submit rule (`parse`, `spec`); the constructor, which every read of a stored spec goes through,
    /// asks only for the parts the type needs to exist.
    @Test
    void theCanonicalConstructor_refusesAMissingPart_notADeadline() {
        var sample = spec(true, "isolated", some(900));
        assertThat(built(rebuilt(sample, "runDeadlineSeconds", some(0)))).as("deadline 0").isTrue();
        assertThat(built(rebuilt(sample, "runDeadlineSeconds", some(-5)))).as("deadline -5").isTrue();
        assertThat(built(rebuilt(sample, "net", null))).as("null net").isFalse();
        assertThat(built(rebuilt(sample, "runDeadlineSeconds", null))).as("null deadline").isFalse();
        assertThat(built(rebuilt(sample, "runDeadlineSeconds", some(60)))).as("control").isTrue();
    }

    @Test
    void theTypedFactory_refusesWhatParseRefuses() {
        assertThat(built(viaFactory(NetMode.ISOLATED, some(60)))).as("control").isTrue();
        assertThat(built(viaFactory(NetMode.HOST, some(0)))).as("deadline 0").isFalse();
        assertThat(built(viaFactory(NetMode.HOST, some(-1)))).as("deadline -1").isFalse();
        assertThat(built(viaFactory(null, none()))).as("null net").isFalse();
    }

    @Test
    void theJsonRead_refusesAnUnknownNet_notADeadline() {
        var valid = MAPPER.writeAsString(spec(true, "isolated", some(900))).unwrap();
        assertThat(read(valid)).as("control").isEqualTo(spec(true, "isolated", some(900)));
        assertThat(read(valid.replace("\"net\":\"isolated\"", "\"net\":\"bridge\""))).as("unknown net").isEqualTo("READ-FAILED");
        assertThat(read(valid.replace("\"net\":\"isolated\"", "\"net\":\"Host\""))).as("net case").isEqualTo("READ-FAILED");
        for (var seconds : List.of(0, -3)) {
            assertThat(read(valid.replace("\"run_deadline_seconds\":900", "\"run_deadline_seconds\":" + seconds))).as("deadline " + seconds)
                      .isInstanceOfSatisfying(Spec.class, stored -> {
                          assertThat(stored.runDeadlineSeconds()).isEqualTo(some(seconds));
                          assertThat(stored.commandChecked().isFailure()).as("no command is made of it").isTrue();
                      });
        }
        assertThat(read(valid.replace("\"net\":\"isolated\"", "\"net\":null"))).as("null net").isEqualTo("READ-FAILED");
    }

    @Test
    void anAbsentDeadline_roundTripsAsAbsent() {
        var plain = spec(false, "host", none());
        assertThat(read(MAPPER.writeAsString(plain).unwrap())).isEqualTo(plain);
    }

    /// VR8: a PASSED under `--net host` is not an answer to a `--net isolated` submit (D1235 reads `host` as a product-cause
    /// source), nor is a run without `--exclusive` or with another deadline: each part is in the key.
    @Test
    void eachPart_isInTheDedupKey() {
        var base = spec(false, "host", none()).dedupKey("v1", Option.none()).unwrap();
        assertThat(spec(false, "host", none()).dedupKey("v1", Option.none()).unwrap()).as("control").isEqualTo(base);
        assertThat(spec(true, "host", none()).dedupKey("v1", Option.none()).unwrap()).as("exclusive").isNotEqualTo(base);
        assertThat(spec(false, "isolated", none()).dedupKey("v1", Option.none()).unwrap()).as("net").isNotEqualTo(base);
        assertThat(spec(false, "host", some(600)).dedupKey("v1", Option.none()).unwrap()).as("deadline").isNotEqualTo(base);
        assertThat(spec(false, "host", some(600)).dedupKey("v1", Option.none()).unwrap()).as("deadline vs other deadline").isNotEqualTo(spec(false, "host", some(601)).dedupKey("v1", Option.none()).unwrap());
    }
}
