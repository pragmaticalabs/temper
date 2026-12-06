package org.pragmatica.temper.v2.agent;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.UnitFixture.GIB;
import static org.pragmatica.temper.v2.agent.UnitFixture.SCRIPT;
import static org.pragmatica.temper.v2.agent.UnitFixture.UID;

/// C-FAST-P3A lint: every job unit carries `RemainAfterExit=yes`, because only an ended unit that stays loaded (`active/exited`) can
/// seal PASS. A vector without it makes every unit not-PASS: fail-closed and visible, so this test refuses such a vector for every
/// kind x exclusive x net x run-deadline shape.
class EveryJobUnitRemainsAfterExitTest {
    private static List<String> properties(List<String> argv) {
        var found = new ArrayList<String>();

        for (var index = 0; index < argv.size() - 1; index++) {
            if (argv.get(index).equals("-p")) {
                found.add(argv.get(index + 1));
            }
        }
        return found;
    }

    @Test
    void everyVectorCarriesExactlyOneRemainAfterExitYes() {
        var argv = UnitArgv.unitArgv(UID, SCRIPT).unwrap();

        for (var shape : UnitFixture.shapes()) {
            var vector = UnitFixture.vector(argv, UnitFixture.offer(shape, 2 * GIB)).unwrap();

            assertThat(properties(vector).stream().filter(property -> property.startsWith("RemainAfterExit")).toList()).as(shape.toString()).containsExactly("RemainAfterExit=yes");
        }
    }
}
