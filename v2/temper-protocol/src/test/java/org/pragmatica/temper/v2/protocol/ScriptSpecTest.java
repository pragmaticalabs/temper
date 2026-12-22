package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.spec.SpecError;

import static org.assertj.core.api.Assertions.assertThat;

/// #550: a `script` spec is one file of the commit and its argv. No rule that reads Maven arguments reads them, and what a script cannot have (a selection, a repeat,
/// a bootstrap) or must name (memory, a run deadline) is refused by `Spec`, the one reader the CLI and the controller share.
class ScriptSpecTest {
    private static final List<String> ARGS = List.of("ops/check.sh", "-Dtest=A", "verify", "test", "--no-such-option", "a;b", "$(x)", "*");
    private static final Option<Integer> MEM = Option.some(4);
    private static final Option<Integer> DEADLINE = Option.some(600);

    private static Result<Spec> parsed(List<String> args, List<String> tests, List<String> its, Option<Integer> mem, int repeat, Option<Integer> deadline) {
        return Spec.parse(RawSpec.rawSpec("pragmaticalabs/temper", Raw.SHA, "script", args, tests, its, mem, repeat, false, List.of(), false, "host", deadline),
                          64 * Raw.GIB);
    }

    private static Result<Spec> parsed(List<String> args) {
        return parsed(args, List.of(), List.of(), MEM, 1, DEADLINE);
    }

    private static void refused(Result<Spec> result, String named) {
        assertThat(result.isFailure()).as(named).isTrue();
        result.onFailure(cause -> assertThat(cause).isInstanceOf(SpecError.Malformed.class))
              .onFailure(cause -> assertThat(cause.message()).contains(named));
    }

    @Test
    void aFileAndArgvThatMavenRulesWouldRefuse_isAScriptSpec() {
        var spec = parsed(ARGS).unwrap();

        assertThat(spec.kind()).isEqualTo(JobKind.SCRIPT);
        assertThat(spec.args()).isEqualTo(ARGS);
    }

    @Test
    void aScriptSpec_survivesTheWire() {
        var spec = parsed(ARGS).unwrap();
        var json = ProtocolJson.mapper().writeAsString(spec).unwrap();

        assertThat(json).contains("\"kind\":\"script\"");
        assertThat(ProtocolJson.mapper().readString(json, Spec.class).unwrap()).isEqualTo(spec);
    }

    @Test
    void whatAScriptCannotHave_orMustName_isMalformedByName() {
        refused(parsed(List.of()), "args");
        refused(parsed(List.of("../x.sh")), "../x.sh");
        refused(parsed(ARGS, List.of("A"), List.of(), MEM, 1, DEADLINE), "tests");
        refused(parsed(ARGS, List.of(), List.of("AIT"), MEM, 1, DEADLINE), "tests");
        refused(parsed(ARGS, List.of(), List.of(), MEM, 2, DEADLINE), "repeat");
        refused(parsed(ARGS, List.of(), List.of(), Option.none(), 1, DEADLINE), "mem");
        refused(parsed(ARGS, List.of(), List.of(), MEM, 1, Option.none()), "runDeadlineSeconds");
    }

    /// #556: a stored script is read whatever it says, and no command is made of one the submit rules refuse.
    @Test
    void aStoredScriptTheSubmitRulesRefuse_isRead_butRunsNoCommand() {
        var json = ProtocolJson.mapper().writeAsString(parsed(ARGS).unwrap()).unwrap();

        for (var change : List.of(List.of("\"ops/check.sh\"", "\"../check.sh\""), List.of("\"tests\":[]", "\"tests\":[\"A\"]"), List.of("\"run_deadline_seconds\":600", "\"run_deadline_seconds\":null"))) {
            var changed = json.replace(change.getFirst(), change.getLast());

            assertThat(changed).as("the wire text holds " + change.getFirst()).isNotEqualTo(json);
            assertThat(ProtocolJson.mapper().readString(changed, Spec.class).unwrap().commandChecked().isFailure()).as(change.getLast()).isTrue();
        }
        assertThat(ProtocolJson.mapper().readString(json, Spec.class).unwrap().commandChecked().isSuccess()).as("control").isTrue();
    }

    @Test
    void aWhitespaceArgument_isRefusedAsForEveryKind() {
        parsed(List.of("ops/check.sh", "a b")).onSuccess(spec -> Assertions.fail("accepted " + spec))
                                              .onFailure(cause -> assertThat(cause).isInstanceOf(SpecError.Refused.class));
    }

    /// The Maven reading of the arguments (`verify`, `-Dtest`) is the control: a build of them would run tests.
    @Test
    void aScript_expectsNoFindings_andHasNoMavenArguments_andNeverDedups() {
        var spec = parsed(ARGS).unwrap();

        assertThat(Spec.expectsFindings(Option.some(spec))).isFalse();
        assertThat(Spec.expectsFindings(Option.some(Specs.buildVerify()))).as("control").isTrue();
        assertThat(spec.mavenArguments()).isEmpty();
        assertThat(spec.dedupKey("v1", Option.none()).isPresent()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"build", "mutate", "exec"})
    void theKindsEveryAgentRuns_areNotAnnounced(String kind) {
        assertThat(JobKind.jobKind(kind).unwrap().announced()).isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = JobKind.class, names = {"BUILD", "MUTATE", "EXEC"}, mode = EnumSource.Mode.EXCLUDE)
    void aKindAddedLater_isAnnounced(JobKind kind) {
        assertThat(kind.announced()).as("an agent of the first three kinds fails its whole poll on " + kind.text()).isTrue();
    }
}
