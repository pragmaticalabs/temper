package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.window.JobMemory;

import static org.assertj.core.api.Assertions.assertThat;

/// Auto-sizing S1: the sampler's max (`own-pinned.max`: line 1 the max in bytes, line 2 the sampled seconds; MARKED GUESS, the design names only the file) and the `oom_kill` of the unit's own `memory.events` copy (the job
/// cgroup is born at 0, so its end count is the delta; MARKED GUESS) travel from the host files through `JobMemory.read` into the sealed record as `mem_pinned_max_bytes`, `mem_sampled_seconds`, `mem_own_oom_kills`. A figure
/// that is not there is `null` in the record, never 0 (FER, as #470's). The record is asserted on its bytes: the record's accessors for the new fields are lane B's.
class SamplerFiguresReachTheRecordTest {
    private static final String ENDED = UnitShowFixture.ended("success", "exited", 0);
    private static final String PEAK = "/out/t1/own-memory.peak";
    private static final String STAT = "/out/t1/own-memory.stat";
    private static final String PINNED = "/out/t1/own-pinned.max";
    private static final String EVENTS = "/out/t1/own-memory.events";
    private static final String STAT_TEXT = "anon 1200000000\nfile 1800000000\nactive_file 10\ninactive_file 20\nfile_dirty 1\nfile_writeback 1\nslab_reclaimable 2\n";
    private static final String EVENTS_TEXT = "low 0\nhigh 0\nmax 4\noom 1\noom_kill 1\n";

    private static String sealed(Path root, JobMemory memory) {
        var fixture = SealFixture.of(root, ENDED).memory(memory);

        assertThat(fixture.sealer().seal(fixture.job(false)).isSuccess()).as("the seal").isTrue();
        return new String(fixture.written.getFirst().bytes(), StandardCharsets.UTF_8);
    }

    @Test
    void theSamplersMaxAndTheOomKills_areRead_andLandInTheRecord(@TempDir Path root, @TempDir Path sealedRoot) {
        var host = FakeHost.under(root)
                           .file(PEAK, "3000000000\n")
                           .file(STAT, STAT_TEXT)
                           .file(PINNED, "6442450944\n120\n")
                           .file(EVENTS, EVENTS_TEXT);
        var memory = JobMemory.read(host.files(), PEAK, STAT, PINNED, EVENTS);

        assertThat(memory.pinnedMaxBytes()).isEqualTo(Option.some(6_442_450_944L));
        assertThat(memory.sampledSeconds()).isEqualTo(Option.some(120L));
        assertThat(memory.ownOomKills()).isEqualTo(Option.some(1L));
        assertThat(sealed(sealedRoot, memory)).contains("\"mem_pinned_max_bytes\":6442450944")
                                                          .contains("\"mem_sampled_seconds\":120")
                                                          .contains("\"mem_own_oom_kills\":1");
    }

    @Test
    void noSamplerFile_isNoFigure_neverZero_andTheOomKillsAreStillRead(@TempDir Path root, @TempDir Path sealedRoot) {
        var host = FakeHost.under(root).file(PEAK, "3000000000\n").file(STAT, STAT_TEXT).file(EVENTS, EVENTS_TEXT);
        var memory = JobMemory.read(host.files(), PEAK, STAT, PINNED, EVENTS);

        assertThat(memory.pinnedMaxBytes()).isEqualTo(Option.none());
        assertThat(memory.sampledSeconds()).isEqualTo(Option.none());
        assertThat(memory.ownOomKills()).isEqualTo(Option.some(1L));
        assertThat(sealed(sealedRoot, memory)).contains("\"mem_pinned_max_bytes\":null")
                                                          .contains("\"mem_sampled_seconds\":null")
                                                          .contains("\"mem_own_oom_kills\":1");
    }
}
