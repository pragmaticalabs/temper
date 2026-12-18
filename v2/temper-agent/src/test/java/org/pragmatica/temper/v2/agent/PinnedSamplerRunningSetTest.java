package org.pragmatica.temper.v2.agent;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.PinnedSampler;
import org.pragmatica.temper.v2.agent.seam.HostDirectory;
import org.pragmatica.temper.v2.agent.seam.HostError;

import static org.assertj.core.api.Assertions.assertThat;

/// Auto-sizing S1: the sampler's running set is read from the agent's cgroup parent (one small listing, never the tickets directory: `TicketListingGrowsWithTheTicketsDirectoryTest` pins that a quiet poll lists it once),
/// so a job adopted after an agent restart is sampled from the first tick. A listing that fails names no job: a missed second, never a sample.
class PinnedSamplerRunningSetTest {
    private static final String JOB_UNIT = BookFixture.AGENT_CG.jobCgroup(EntryFixtures.ID)
                                                               .substring(BookFixture.AGENT_CG.parent().length() + 1);

    @Test
    void theJobUnitsInTheAgentsParent_areTheRunningJobs_otherNamesAreNot() {
        HostDirectory directories = path -> Result.success(List.of("other.slice", JOB_UNIT, "temper-job-not-a-ticket.service", "temper-job-" + EntryFixtures.ID.value() + ".scope"));

        assertThat(PinnedSampler.running(directories, BookFixture.AGENT_CG).get()).containsExactly(EntryFixtures.ID);
    }

    @Test
    void aParentThatCannotBeListed_namesNoJob() {
        HostDirectory directories = path -> HostError.Absent.absent(path).result();

        assertThat(PinnedSampler.running(directories, BookFixture.AGENT_CG).get()).isEmpty();
    }
}
