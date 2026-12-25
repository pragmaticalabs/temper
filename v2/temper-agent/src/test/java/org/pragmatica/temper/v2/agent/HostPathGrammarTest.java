package org.pragmatica.temper.v2.agent;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.agent.seam.Grammar;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.assertj.core.api.Assertions.assertThat;

/// Which grammar each entry of the `HostPath` table is read against. Two one-number files differ only by the grammar's name, so a
/// swapped grammar reads every figure just the same: the pairing itself is what this test pins, for every entry.
class HostPathGrammarTest {
    private static final Map<HostPath, Grammar> EXPECTED = Map.ofEntries(Map.entry(HostPath.MEMINFO, Grammar.MEMINFO),
                                                                         Map.entry(HostPath.LOADAVG, Grammar.LOADAVG),
                                                                         Map.entry(HostPath.ROOT_MEMORY_STAT, Grammar.ROOT_MEMORY_STAT),
                                                                         Map.entry(HostPath.ARC_MAX, Grammar.ARC_MAX),
                                                                         Map.entry(HostPath.ARCSTATS, Grammar.ARCSTATS),
                                                                         Map.entry(HostPath.CGROUP_MEMORY_CURRENT, Grammar.MEMORY_CURRENT),
                                                                         Map.entry(HostPath.CGROUP_MEMORY_STAT, Grammar.CGROUP_MEMORY_STAT),
                                                                         Map.entry(HostPath.CGROUP_MEMORY_PEAK, Grammar.MEMORY_PEAK),
                                                                         Map.entry(HostPath.CGROUP_MEMORY_MAX, Grammar.MEMORY_MAX),
                                                                         Map.entry(HostPath.VMSTAT, Grammar.VMSTAT),
                                                                         Map.entry(HostPath.CGROUP_MEMORY_EVENTS, Grammar.MEMORY_EVENTS),
                                                                         Map.entry(HostPath.CGROUP_MEMORY_EVENTS_LOCAL, Grammar.MEMORY_EVENTS_LOCAL),
                                                                         Map.entry(HostPath.PROC_SELF_STATUS, Grammar.PROC_STATUS),
                                                                         Map.entry(HostPath.PROC_STATUS, Grammar.PROC_STATUS),
                                                                         Map.entry(HostPath.PROC_CGROUP, Grammar.PROC_CGROUP),
                                                                         Map.entry(HostPath.PROC_SELF_CGROUP, Grammar.PROC_CGROUP),
                                                                         Map.entry(HostPath.PROC_SELF_MOUNTINFO, Grammar.MOUNTINFO),
                                                                         Map.entry(HostPath.VM_MIN_FREE_KBYTES, Grammar.MIN_FREE_KBYTES),
                                                                         Map.entry(HostPath.VM_WATERMARK_SCALE_FACTOR, Grammar.WATERMARK_SCALE_FACTOR),
                                                                         Map.entry(HostPath.CGROUP_EVENTS, Grammar.CGROUP_EVENTS),
                                                                         Map.entry(HostPath.CGROUP_OOM_GROUP, Grammar.OOM_GROUP),
                                                                         Map.entry(HostPath.CGROUP_ROOT, Grammar.NO_TEXT),
                                                                         Map.entry(HostPath.CGROUP_DIR, Grammar.NO_TEXT),
                                                                         Map.entry(HostPath.ATQ, Grammar.NO_TEXT));

    @Test
    void theTableOfThisTestNamesEveryEntry() {
        assertThat(EXPECTED.keySet()).containsExactlyInAnyOrder(HostPath.values());
    }

    @Test
    void everyEntryIsReadAgainstItsOwnGrammar() {
        for (var entry : HostPath.values()) {
            assertThat(entry.grammar()).as(entry.name()).isSameAs(EXPECTED.get(entry));
        }
    }

    @Test
    void theOneNumberGrammarsOfTheEntriesAreNamedForTheirFile() {
        assertThat(HostPath.VM_MIN_FREE_KBYTES.grammar().what()).isEqualTo("min_free_kbytes");
        assertThat(HostPath.VM_WATERMARK_SCALE_FACTOR.grammar().what()).isEqualTo("watermark_scale_factor");
        assertThat(HostPath.CGROUP_OOM_GROUP.grammar().what()).isEqualTo("memory.oom.group");
    }
}
