package org.pragmatica.temper.v2.agent;

import org.pragmatica.temper.v2.agent.seam.HostText;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// `HostText.holdingGroup`: the cgroup above a unit's `ControlGroup` (C-R1-OOM-ATTRIB reads its `oom_kill`), never a literal path.
class HostTextHoldingGroupTest {
    @Test
    void theHolderIsTheCgroupAboveTheUnitsOwn() {
        assertThat(HostText.holdingGroup("/temper.slice/user@1001.service/app.slice/temper-docker.service").unwrap())
            .isEqualTo("/temper.slice/user@1001.service/app.slice");
    }

    @Test
    void aTrailingSlashDoesNotMakeTheUnitItsOwnHolder() {
        assertThat(HostText.holdingGroup("/a/b/").unwrap()).isEqualTo("/a");
        assertThat(HostText.holdingGroup("/a/b//").unwrap()).isEqualTo("/a");
    }

    @Test
    void theRootHasNoHolderAndIsRefused() {
        assertRefused("/");
    }

    @Test
    void anEmptyValueIsRefused() {
        assertRefused("");
    }

    @Test
    void aGroupWithoutAParentIsRefusedNeverItsOwnHolder() {
        assertRefused("/docker.service");
        assertRefused("docker.service");
    }

    @Test
    void aUnitDirectlyUnderTemperSliceIsRefusedBecauseTheSliceHoldsTheJobUnits() {
        assertRefused("/temper.slice/x.service");
        assertRefused("/user.slice/temper.slice/x.service");
    }

    private static void assertRefused(String controlGroup) {
        var holder = HostText.holdingGroup(controlGroup);

        assertThat(holder.isFailure()).as("holder of '" + controlGroup + "'").isTrue();
    }
}
