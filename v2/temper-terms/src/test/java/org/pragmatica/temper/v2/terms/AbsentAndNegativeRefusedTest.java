package org.pragmatica.temper.v2.terms;

import java.nio.file.Path;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/// Two refusals that keep the one-integer invariant: a term the host does not have (C and P on a non-controller host,
/// G2 §4 presence rule) is never printed as 0 or a default (terms-absent, 83); and a derive that would come out
/// negative is never printed (terms-negative, 83), because "-5" is not ^[0-9]+$.
class AbsentAndNegativeRefusedTest {
    static Stream<String> controllerOnlyCommands() {
        return Commands.all().stream().filter(Commands.NEEDS_CONTROLLER::contains);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("controllerOnlyCommands")
    void controllerTerm_onANonControllerHost_isRefused83TermsAbsent(String command, @TempDir Path dir) {
        var terms = Fixtures.write(dir, "terms", Fixtures.nonController());
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        Asserts.refused(Commands.run(command, terms, meminfo), 83, "terms-absent", command);
    }

    @Test
    void closedSumAboveMemtotal_qIsNotPrinted_refused83(@TempDir Path dir) {
        var text = Fixtures.replace(Fixtures.CONTROLLER, "memtotal = 67108864000", "memtotal = 20000000000");
        var terms = Fixtures.write(dir, "terms", text);
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        Asserts.refused(Commands.run("derive q", terms, meminfo), 83, "terms-negative", "derive q");
        Asserts.refused(Commands.run("derive h_nominal", terms, meminfo), 83, "terms-negative", "derive h_nominal");
        Asserts.oneInteger(Commands.run("derive bmax", terms, meminfo), "derive bmax");
    }

    @Test
    void agentLargerThanQ_hNominalIsNotPrinted_refused83(@TempDir Path dir) {
        var text = Fixtures.setField(Fixtures.CONTROLLER, "terms.A", "value", "value = 46472888321");
        var terms = Fixtures.write(dir, "terms", text);
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        Asserts.oneInteger(Commands.run("derive q", terms, meminfo), "derive q");
        Asserts.refused(Commands.run("derive h_nominal", terms, meminfo), 83, "terms-negative", "derive h_nominal");
    }

    @Test
    void agentEqualToQ_hNominalIsZero_notARefusal(@TempDir Path dir) {
        var text = Fixtures.setField(Fixtures.CONTROLLER, "terms.A", "value", "value = 46472888320");
        var terms = Fixtures.write(dir, "terms", text);
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        assertThat(Commands.run("derive h_nominal", terms, meminfo).stdout()).isEqualTo("0\n");
    }

    @Test
    void reserveAboveMemtotal_headroomBaseIsNotPrinted_refused83(@TempDir Path dir) {
        var text = Fixtures.setField(Fixtures.CONTROLLER, "terms.reserve", "value", "value = 67108864001");
        var terms = Fixtures.write(dir, "terms", text);
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        Asserts.refused(Commands.run("derive headroom_base", terms, meminfo), 83, "terms-negative", "derive headroom_base");
    }
}
