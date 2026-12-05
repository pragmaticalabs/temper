package org.pragmatica.temper.v2.agent;

import java.nio.file.Files;
import java.nio.file.Path;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.adapter.DiskRecordWriter;
import org.pragmatica.temper.v2.agent.adapter.DiskRecordWriter.Channel;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.unit.UnitError;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Unit.unit;

/// F6 of the round-2 review, at the `Sealer`: the record is linked into place and the directory sync then fails. The seal reports
/// failure and issues no stop (the record is published but not proven durable, and the unit is stopped only after a durable
/// record). A retry of `seal` is refused as `AlreadySealed` and writes nothing: the way out is `release(id)` alone, which stops the
/// unit of a sealed ticket (IB4). `seal` never succeeds a second time, by design; WP9's poll must call `release` for a sealed
/// ticket whose unit is still loaded.
class SealerDirectorySyncFailureTest {
    private static final String ENDED = UnitShowFixture.ended("success", "exited", 0);

    /// The real files, with the force of a directory failing: the channel of a file is the production one.
    private static DiskRecordWriter.Opener directoryForceFails() {
        return file -> Files.isDirectory(file)
                       ? Result.success(failingForce(file))
                       : DiskRecordWriter.channels().open(file);
    }

    private static Channel failingForce(Path directory) {
        return new Channel() {
            @Override
            public Result<Unit> force() {
                return HostError.Unreadable.unreadable(directory.toString(), "I/O error").result();
            }

            @Override
            public Result<Unit> close() {
                return Result.success(unit());
            }
        };
    }

    private static SealFixture failingDirectorySync(Path dir) throws Exception {
        Files.createDirectories(dir.resolve("t00000000001"));
        return SealFixture.of(dir.resolve("host"), ENDED).onDisk(dir, directoryForceFails());
    }

    @Test
    void aFailedDirectorySyncFailsTheSealLeavesTheRecordAndNeverStopsTheUnit(@TempDir Path dir) throws Exception {
        var fixture = failingDirectorySync(dir);

        var sealed = fixture.sealer().seal(fixture.job(false));

        assertThat(sealed.isFailure()).isTrue();
        assertThat(Files.isRegularFile(dir.resolve("t00000000001").resolve("record.json"))).isTrue();
        assertThat(fixture.events).doesNotContain("stop");
    }

    @Test
    void theRetryOfSealIsRefusedAndWritesNothingAndReleaseAloneStopsTheUnit(@TempDir Path dir) throws Exception {
        var fixture = failingDirectorySync(dir);
        var sealer = fixture.sealer();
        sealer.seal(fixture.job(false));
        var first = Files.readAllBytes(dir.resolve("t00000000001").resolve("record.json"));
        fixture.events.clear();

        var retry = sealer.seal(fixture.job(false));

        assertThat(UnitFixture.causeOf(retry)).isInstanceOf(UnitError.AlreadySealed.class);
        assertThat(fixture.events).isEmpty();
        assertThat(Files.readAllBytes(dir.resolve("t00000000001").resolve("record.json"))).isEqualTo(first);

        sealer.release(SealFixture.TICKET).unwrap();

        assertThat(fixture.events).containsExactly("stop");
    }
}
