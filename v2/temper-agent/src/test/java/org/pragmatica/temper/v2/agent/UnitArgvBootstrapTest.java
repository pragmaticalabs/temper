package org.pragmatica.temper.v2.agent;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.NetMode;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.UnitFixture.GIB;
import static org.pragmatica.temper.v2.agent.UnitFixture.SCRIPT;
import static org.pragmatica.temper.v2.agent.UnitFixture.UID;

/// #379: the run phase carries `--bootstrap <modules>` (the spec's validated list, comma-joined) before `--`, and only when the spec has one. The Maven arguments after `--` and the unit's `MAVEN_ARGS` are the main
/// run's alone: the bootstrap list is in neither.
class UnitArgvBootstrapTest {
    private static final String SHA = "0123456789abcdef0123456789abcdef01234567";

    private static List<String> vector(Option<List<String>> bootstrap) {
        var spec = Spec.spec("pragmaticalabs/pragmatica", SHA, JobKind.BUILD, List.of("-pl", "core", "-am", "jbct:check"), List.of(), List.of(), Option.none(), 1, false, List.of(), false, NetMode.HOST, Option.some(600), bootstrap)
                       .unwrap();
        var argv = UnitArgv.unitArgv(UID, SCRIPT).unwrap().withLayout(UnitArgv.Layout.layout("/home/temper/.temper/ws", "/home/temper/.temper/mirror", "/home/temper/.temper/out", "/home/temper/.temper/jobs"));

        return argv.start(TicketId.fromWire("t00000000001"), 2 * GIB, spec, Option.some("source-sha256")).unwrap();
    }

    @Test
    void theRunPhaseCarriesTheModulesBeforeTheSeparator() {
        var line = String.join(" ", vector(Option.some(List.of("jbct/jbct-maven-plugin", "jbct/slice-processor"))));

        assertThat(line).contains(" --bootstrap jbct/jbct-maven-plugin,jbct/slice-processor -- -pl core -am jbct:check");
        assertThat(line).as("the unit's MAVEN_ARGS is the main run's").contains("MAVEN_ARGS=-pl core -am jbct:check ");
        assertThat(line).doesNotContain("MAVEN_ARGS=-pl core -am jbct:check jbct");
    }

    @Test
    void aSpecWithoutOneHasNoFlag() {
        assertThat(String.join(" ", vector(Option.none()))).doesNotContain("--bootstrap");
    }
}
