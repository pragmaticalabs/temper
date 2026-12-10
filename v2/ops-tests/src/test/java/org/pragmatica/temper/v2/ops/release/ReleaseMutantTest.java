package org.pragmatica.temper.v2.ops.release;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/// The instrument check for the release guards (#301: each new guard needs a mutant shown red). For each guard, the fixture's copy of the scripts
/// has that one guard line disabled, and the attack ReleaseRemoteTest / ReleaseGateTest pins is run on it: the guard's refusal is gone (the pinning
/// test would be red), so the test can see the guard. A guard whose mutant still refuses with the same words would be a guard no test sees.
class ReleaseMutantTest {
    @TempDir
    Path work;

    static List<String> guards() {
        return ReleaseRemoteTest.SAYS.keySet().stream().sorted().toList();
    }

    @ParameterizedTest
    @MethodSource("guards")
    void disablingTheGuardSilencesItsRefusal(String guard) throws Exception {
        var f = new ReleaseFixture(work, List.of(guard));

        f.greenAtSha();

        var r = ReleaseRemoteTest.attack(f, guard);

        assertThat(r.out()).as("<<mutant %s: its refusal must be gone>>", guard).doesNotContain(ReleaseRemoteTest.SAYS.get(guard));
        assertThat(r.rc()).as("<<mutant %s ran to a release or a later refusal, not a broken script>> %s", guard, r.out()).isIn(0, 3);
    }
}
