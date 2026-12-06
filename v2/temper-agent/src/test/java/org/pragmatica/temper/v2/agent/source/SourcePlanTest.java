package org.pragmatica.temper.v2.agent.source;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.source.SourceStep.*;

class SourcePlanTest {
    @Test
    void aBundleSourceUnbundlesThenRunsTheGateBeforeEveryRun() {
        assertThat(SourcePlan.plan(true, true, 2))
            .containsExactly(UNBUNDLE, WORKTREE, VERIFY, CONFIG_CHECK, GATE, RUN, RUN, STATUS);
    }

    @Test
    void aNoGateBundleSourceHasNoGateStep() {
        assertThat(SourcePlan.plan(true, false, 1))
            .containsExactly(UNBUNDLE, WORKTREE, VERIFY, CONFIG_CHECK, RUN, STATUS);
    }

    @Test
    void aShaSourceFetchesAndNeverGates() {
        List<SourceStep> plan = SourcePlan.plan(false, true, 1);

        assertThat(plan).containsExactly(FETCH, WORKTREE, VERIFY, CONFIG_CHECK, RUN, STATUS);
    }
}
