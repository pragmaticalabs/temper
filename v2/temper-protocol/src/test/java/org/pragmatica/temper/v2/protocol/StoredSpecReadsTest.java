package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.NetMode;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;

/// temper#556: a submit rule added by a later release never makes a stored spec unreadable; `parse` and `spec` still refuse it.
class StoredSpecReadsTest {
    private static final String REPO = "pragmaticalabs/temper";

    private static Spec valid(JobKind kind, List<String> args, List<String> mutantIds) {
        return Spec.spec(REPO, Raw.SHA, kind, args, List.of(), List.of(), Option.none(), 1, false, mutantIds, false, NetMode.HOST,
                         Option.none())
                   .unwrap();
    }

    private static boolean reads(String json) {
        return ProtocolJson.mapper().readString(json, Spec.class).isSuccess();
    }

    private static String json(Spec spec) {
        return ProtocolJson.mapper().writeAsString(spec).unwrap();
    }

    @Test
    void storedMutateWithRepeat_reads_andSubmitStillRefusesIt() {
        var stored = json(valid(JobKind.MUTATE, List.of(), List.of("m1"))).replace("\"repeat\":1", "\"repeat\":5");

        assertThat(stored).contains("\"repeat\":5");
        assertThat(reads(stored)).as("stored row").isTrue();

        var raw = RawSpec.rawSpec(REPO, Raw.SHA, "mutate", List.of(), List.of(), List.of(), Option.none(), 5, false, List.of("m1"), false,
                                  "host", Option.none());

        Spec.parse(raw, 64 * Raw.GIB)
            .onSuccess(spec -> assertThat(spec).as("parse must refuse").isNull())
            .onFailure(cause -> assertThat(cause.message()).contains("repeat"));
        assertThat(Spec.spec(REPO, Raw.SHA, JobKind.MUTATE, List.of(), List.of(), List.of(), Option.none(), 5, false, List.of("m1"),
                             false, NetMode.HOST, Option.none())
                       .isFailure()).as("spec(...)").isTrue();
    }

    @Test
    void storedRawSelector_reads_andSubmitStillRefusesIt() {
        var stored = json(valid(JobKind.BUILD, List.of("verify"), List.of())).replace("\"verify\"", "\"verify\",\"-Dtest=X\"");

        assertThat(stored).contains("-Dtest=X");
        assertThat(reads(stored)).as("stored row").isTrue();
        assertThat(Spec.parse(Raw.build(List.of("verify", "-Dtest=X")), 64 * Raw.GIB).isFailure()).as("parse").isTrue();
        assertThat(Spec.spec(REPO, Raw.SHA, JobKind.BUILD, List.of("verify", "-Dtest=X"), List.of(), List.of(), Option.none(), 1, false,
                             List.of(), false, NetMode.HOST, Option.none())
                       .isFailure()).as("spec(...)").isTrue();
    }
}
