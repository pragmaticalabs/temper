package org.pragmatica.temper.v2.agent.manifest;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.NetMode;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// The planner of a ticket's manifest (m1-design §2.2) from the spec's Maven arguments: the reach of the main step, its selection options in the effective-POM step, the
/// forced repository last, and no manifest for a step that reaches no test phase.
class ManifestPlannerTest {
    private static final TicketId ID = TicketId.fromWire("t00000000001");

    private static Spec spec(String... args) {
        return selecting(List.of(), List.of(), args);
    }

    private static Spec selecting(List<String> tests, List<String> its, String... args) {
        return Spec.spec("pragmaticalabs/temper",
                         "a".repeat(40),
                         JobKind.BUILD,
                         List.of(args),
                         tests,
                         its,
                         Option.none(),
                         1,
                         false,
                         List.of(),
                         false,
                         NetMode.HOST,
                         Option.some(3600))
                   .unwrap();
    }

    @Test
    void aTestPhase_reachesTest_andTheProbeCarriesTheSelectionThenTheRepository() {
        var planned = ManifestPlanner.plan(spec("test", "-pl", "m", "-am", "-Dfoo=bar"), ID).unwrap();

        assertThat(planned.reach()).isEqualTo(Reach.TEST);
        assertThat(planned.pomArgs()).containsExactly("-B",
                                                      ManifestSpec.EFFECTIVE_POM_GOAL,
                                                      "-Doutput=${ws}/.home/.temper/effective-pom-t00000000001.xml",
                                                      "-pl",
                                                      "m",
                                                      "-am",
                                                      "-Dfoo=bar",
                                                      "-Dmaven.repo.local=${ws}/.m2-local",
                                                      "-Dmaven.repo.local.tail=/srv/temper/m2-seed-terra");
        assertThat(planned.userProperties()).containsEntry("foo", "bar");
    }

    @Test
    void verify_reachesTheIntegrationTests_andItsSelectionIsKept() {
        var planned = ManifestPlanner.plan(selecting(List.of(), List.of("XIT"), "verify"),
                                           ID).unwrap();

        assertThat(planned.reach()).isEqualTo(Reach.INTEGRATION_TEST);
        assertThat(planned.itTest()).isEqualTo(Option.some("XIT"));
        assertThat(planned.test()).isEqualTo(Option.none());
    }

    @Test
    void aStepThatReachesNoTestPhase_hasNoManifest() {
        assertThat(ManifestPlanner.plan(spec("compile"), ID).isPresent()).isFalse();
    }
}
