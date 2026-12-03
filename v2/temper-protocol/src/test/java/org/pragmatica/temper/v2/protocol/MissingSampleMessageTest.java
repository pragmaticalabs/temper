package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// Round 3, item 3 (M2, accepted as fail-closed): a new protocol record turns the sample sweeps red until it has a sample; that
/// is the enforcement. The failure names each type and the action: "add a sample for <Type>".
class MissingSampleMessageTest {
    @Test
    void theFailure_namesEachTypeAndTheAction() {
        var message = ProtocolTypes.addSampleFor(List.of("org.x.ZzPlant", "org.x.Other"), "SomeTest.samples");

        assertThat(message).contains("add a sample for org.x.ZzPlant").contains("add a sample for org.x.Other").contains("SomeTest.samples");
    }
}
