package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.window.JobMemory;

import static org.assertj.core.api.Assertions.assertThat;

/// #470: the job cgroup's `memory.peak` and the `anon` of its `memory.stat`, read from the copies the unit left at its end. A figure that is there is read; a copy that is not there, or that fits no grammar, is an absent figure,
/// never 0 (C-S2-HOSTREAD), and the other figure is read on its own.
class JobMemoryReadTest {
    private static final String PEAK = "/out/t1/own-memory.peak";
    private static final String STAT = "/out/t1/own-memory.stat";
    private static final String STAT_TEXT = "anon 1200000000\nfile 1800000000\nactive_file 10\ninactive_file 20\nfile_dirty 1\nfile_writeback 1\nslab_reclaimable 2\n";

    private static JobMemory read(FakeHost host) {
        return JobMemory.read(host.files(), PEAK, STAT, "/no/pinned/copy", "/no/events/copy");
    }

    @Test
    void bothCopiesPresent_giveBothFigures_peakAndAnonApart(@TempDir Path root) {
        var memory = read(FakeHost.under(root).file(PEAK, "3000000000\n").file(STAT, STAT_TEXT));

        assertThat(memory.peakBytes()).isEqualTo(Option.some(3_000_000_000L));
        assertThat(memory.anonEndBytes()).isEqualTo(Option.some(1_200_000_000L));
    }

    @Test
    void noCopies_giveNoFigures_neverZero(@TempDir Path root) {
        var memory = read(FakeHost.under(root));

        assertThat(memory).isEqualTo(JobMemory.absent());
        assertThat(memory.peakBytes()).isEqualTo(Option.none());
        assertThat(memory.anonEndBytes()).isEqualTo(Option.none());
    }

    @Test
    void aCopyThatCannotBeRead_isAnAbsentFigure_andTheOtherIsStillRead(@TempDir Path root) {
        var memory = read(FakeHost.under(root).unreadable(PEAK).file(STAT, STAT_TEXT));

        assertThat(memory.peakBytes()).isEqualTo(Option.none());
        assertThat(memory.anonEndBytes()).isEqualTo(Option.some(1_200_000_000L));
    }

    @Test
    void aCopyThatFitsNoGrammar_isAnAbsentFigure(@TempDir Path root) {
        var memory = read(FakeHost.under(root).file(PEAK, "lots\n").file(STAT, "garbage\n"));

        assertThat(memory).isEqualTo(JobMemory.absent());
    }

    @Test
    void aStatWithoutAnon_isAnAbsentAnon_notZero(@TempDir Path root) {
        var memory = read(FakeHost.under(root).file(PEAK, "5\n")
                                  .file(STAT, "active_file 10\ninactive_file 20\nfile_dirty 1\nfile_writeback 1\nslab_reclaimable 2\n"));

        assertThat(memory.peakBytes()).isEqualTo(Option.some(5L));
        assertThat(memory.anonEndBytes()).isEqualTo(Option.none());
    }

    /// Auto-sizing S1: at seal the live sampler's figures replace the file's where it has them (its seconds are exact, the file's lag), and a sampler that holds none leaves the file's figures as read.
    @Test
    void theLiveSamplersFigures_replaceTheFilesWhereThereAreSome() {
        var fromFile = JobMemory.jobMemory(Option.some(1L), Option.some(2L), Option.some(10L), Option.some(60L), Option.some(0L));

        assertThat(fromFile.sampled(Option.some(12L), Option.some(63L))).isEqualTo(JobMemory.jobMemory(Option.some(1L), Option.some(2L), Option.some(12L), Option.some(63L), Option.some(0L)));
        assertThat(fromFile.sampled(Option.none(), Option.none())).isEqualTo(fromFile);
    }
}
