package org.pragmatica.temper.v2.agent.source;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.source.SourceStep.*;

class SourcePlanTest {
    @Test
    void aBundleSourceUnbundlesThenRunsEveryRun() {
        assertThat(SourcePlan.plan(true, 2)).containsExactly(UNBUNDLE, WORKTREE, VERIFY, CONFIG_CHECK, RUN, RUN, STATUS);
    }

    @Test
    void aShaSourceFetchesInstead() {
        assertThat(SourcePlan.plan(false, 1)).containsExactly(FETCH, WORKTREE, VERIFY, CONFIG_CHECK, RUN, STATUS);
    }
}
