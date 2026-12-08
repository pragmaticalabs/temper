package org.pragmatica.temper.v2.agent;

import org.pragmatica.temper.v2.agent.seam.HostText;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// `HostText.holdingGroup`: the cgroup above a unit's `ControlGroup` (C-R1-OOM-ATTRIB reads its `oom_kill`), never a literal path.
class HostTextHoldingGroupTest {
    @Test
    void theHolderIsTheCgroupAboveTheUnitsOwn() {
        assertThat(HostText.holdingGroup("/temper.slice/user@1001.service/app.slice/temper-docker.service"))
            .isEqualTo("/temper.slice/user@1001.service/app.slice");
    }

    @Test
    void aTrailingSlashDoesNotMakeTheUnitItsOwnHolder() {
        assertThat(HostText.holdingGroup("/a/b/")).isEqualTo("/a");
    }

    @Test
    void theRootHasNoHolderOfItsOwn() {
        assertThat(HostText.holdingGroup("/")).isNotEqualTo("/");
    }

    @Test
    void anEmptyValueIsNotItsOwnHolder() {
        assertThat(HostText.holdingGroup("")).isNotEqualTo("");
    }

    @Test
    void aGroupWithoutAParentIsNotItsOwnHolder() {
        assertThat(HostText.holdingGroup("/docker.service")).isNotEqualTo("/docker.service");
    }

    @Test
    void aUnitDirectlyUnderTemperSliceIsNotHeldByTemperSlice() {
        assertThat(HostText.holdingGroup("/temper.slice/x.service")).isNotEqualTo("/temper.slice");
    }
}
