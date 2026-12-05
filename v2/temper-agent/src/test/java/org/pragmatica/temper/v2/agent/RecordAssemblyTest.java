package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.unit.FindingsSource;
import org.pragmatica.temper.v2.agent.unit.UnitError;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowKills;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// 7a, the record assembly (VR1, VR2, VR3): the window's counters come from the end read, the counts, the summary and the manifest
/// result from the run's findings, each as the source gave it. A source that has no findings fails the seal: no record is written
/// and no unit is stopped, so a made-up zero never reaches the controller.
class RecordAssemblyTest {
    private static final String SHOW = UnitShowFixture.ended("exit-code", "exited", 1);

    private static TicketRecord written(SealFixture fixture) {
        return BookStores.MAPPER.readString(new String(fixture.written.getFirst().bytes(), StandardCharsets.UTF_8), TicketRecord.class).unwrap();
    }

    @Test
    void theCountsTheSummaryAndTheManifestResultAreTheFindingsOwn(@TempDir Path root) {
        var fixture = SealFixture.of(root, SHOW);

        fixture.sealer().seal(fixture.job(false)).unwrap();
        var record = written(fixture);

        assertThat(record.counts().surefire().testcases()).isEqualTo(40);
        assertThat(record.counts().surefire().failed()).isEqualTo(2);
        assertThat(record.counts().failsafe().testcases()).isEqualTo(12);
        assertThat(record.counts().failsafe().failed()).isEqualTo(1);
        assertThat(record.summary().failures()).containsExactly("ATest#first", "BTest#second");
        assertThat(record.summary().firstError()).isEqualTo("boom\nat Foo.bar\n");
        assertThat(record.manifest().missing()).containsExactly("BTest");
        assertThat(record.manifest().drift()).containsExactly("CTest");
    }

    @Test
    void theWindowCountersAreTheEndReadsNotTheQuietDefault(@TempDir Path root) {
        var fixture = SealFixture.of(root, SHOW).ownKilled();

        fixture.sealer().seal(fixture.job(false)).unwrap();
        var record = written(fixture);

        assertThat(record.window()).isEqualTo(WindowKills.OWN);
        assertThat(record.deltas()).isNotEqualTo(WindowDeltas.quiet());
    }

    @Test
    void aSourceWithoutFindingsFailsTheSealAndNothingIsWrittenOrStopped(@TempDir Path root) {
        var fixture = SealFixture.of(root, SHOW).findings(FindingsSource.unproduced());

        var sealed = fixture.sealer().seal(fixture.job(false));

        assertThat(FixtureCauses.of(sealed)).isInstanceOf(UnitError.FindingsNotProduced.class);
        assertThat(fixture.written).isEmpty();
        assertThat(fixture.events).doesNotContain("write", "stop");
    }

    @Test
    void aSourceThatFailsFailsTheSealWithItsOwnCause(@TempDir Path root) {
        var down = Causes.cause("reports unreadable");
        var fixture = SealFixture.of(root, SHOW).findings(id -> down.result());

        var sealed = fixture.sealer().seal(fixture.job(false));

        assertThat(FixtureCauses.of(sealed)).isEqualTo(down);
        assertThat(fixture.written).isEmpty();
    }

    @Test
    void theWholeSealOnDiskCarriesTheFindingsInTheFile(@TempDir Path root) throws Exception {
        var fixture = SealFixture.of(root, SHOW).onDisk(root);
        Files.createDirectories(root.resolve("t00000000001"));

        fixture.sealer().seal(fixture.job(false)).unwrap();
        var text = Files.readString(root.resolve("t00000000001").resolve("record.json"));

        assertThat(text).contains("ATest#first").contains("CTest");
    }
}
