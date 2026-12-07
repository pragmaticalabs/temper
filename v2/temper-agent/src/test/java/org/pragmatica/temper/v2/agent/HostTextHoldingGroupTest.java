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
    void aCgroupDirectlyUnderTheRootIsItsOwnHolder() {
        assertThat(HostText.holdingGroup("/docker.service")).isEqualTo("/docker.service");
    }

    @Test
    void aGroupWithoutASlashIsItsOwnHolder() {
        assertThat(HostText.holdingGroup("docker.service")).isEqualTo("docker.service");
    }
}
