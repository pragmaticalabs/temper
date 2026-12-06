package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.adapter.RecordDigest;
import org.pragmatica.temper.v2.agent.unit.UnitError;
import org.pragmatica.temper.v2.protocol.record.ArchiveRef;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// The archive of a sealed run (delta-log-laneclose §1.1, RP-A): an uncompressed POSIX tar of exactly the log tail (at most 2 MiB; a
/// longer log is cut to its last 2 MiB, never refused) and the reports; its `{sha256, size}` is a field of `record.json` and is
/// written BEFORE the record's hash H is taken, so changing it changes H. The tar is read here by a reader of its own, not by the code
/// that wrote it.
class ArchiveSealTest {
    private static final String SHOW = UnitShowFixture.ended("exit-code", "exited", 1);
    private static final int BOUND = 2 << 20;

    private static String sha256(byte[] bytes) {
        return RecordDigest.sha256(bytes).unwrap();
    }

    /// The record as the seal wrote it, read back from the written bytes.
    private static TicketRecord written(SealFixture fixture) {
        return BookStores.MAPPER.readString(text(fixture), TicketRecord.class).unwrap();
    }

    private static String text(SealFixture fixture) {
        return new String(fixture.written.getFirst().bytes(), StandardCharsets.UTF_8);
    }

    private static byte[] patterned(int size) {
        var bytes = new byte[size];

        for (var i = 0; i < size; i++) {
            bytes[i] = (byte) (i % 251);
        }
        return bytes;
    }

    @Test
    void theRecordNamesTheKeptArchiveBySha256AndSize(@TempDir Path root) {
        var fixture = SealFixture.of(root, SHOW).log("tail\n".getBytes(StandardCharsets.UTF_8)).reports("<testsuite/>".getBytes(StandardCharsets.UTF_8));

        fixture.sealer().seal(fixture.job(false)).unwrap();
        var kept = fixture.keptArchive();
        var named = written(fixture).archive().or(() -> new ArchiveRef("", -1, Option.none()));

        assertThat(named.sha256()).isEqualTo(sha256(kept));
        assertThat(named.size()).isEqualTo(kept.length);
    }

    @Test
    void theArchiveFieldIsInTheBytesTheSealedHashCovers(@TempDir Path root) {
        var fixture = SealFixture.of(root, SHOW).log("tail\n".getBytes(StandardCharsets.UTF_8));

        var sealed = fixture.sealer().seal(fixture.job(false)).unwrap();
        var named = written(fixture).archive().or(() -> new ArchiveRef("", -1, Option.none())).sha256();

        assertThat(sealed.hash()).isEqualTo(sha256(fixture.written.getFirst().bytes()));
        assertThat(text(fixture)).contains(named);
    }

    @Test
    void aRecordWhoseArchiveFieldIsChangedIsNotTheSealedRecord(@TempDir Path root) {
        var fixture = SealFixture.of(root, SHOW).log("tail\n".getBytes(StandardCharsets.UTF_8));

        var sealed = fixture.sealer().seal(fixture.job(false)).unwrap();
        var named = written(fixture).archive().or(() -> new ArchiveRef("", -1, Option.none())).sha256();
        var changed = text(fixture).replace(named, "0".repeat(64));

        assertThat(named).hasSize(64);
        assertThat(sha256(changed.getBytes(StandardCharsets.UTF_8))).isNotEqualTo(sealed.hash());
    }

    @Test
    void theTarHoldsExactlyTheLogTailAndTheReports(@TempDir Path root) {
        var log = "line one\nline two\n".getBytes(StandardCharsets.UTF_8);
        var reports = "<testsuite tests=\"1\"/>".getBytes(StandardCharsets.UTF_8);
        var fixture = SealFixture.of(root, SHOW).log(log).reports(reports);

        fixture.sealer().seal(fixture.job(false)).unwrap();
        var kept = fixture.keptArchive();
        var members = Tar.members(kept);

        assertThat(members.keySet()).containsExactly("log", "reports.xml");
        assertThat(members.get("log")).isEqualTo(log);
        assertThat(members.get("reports.xml")).isEqualTo(reports);
        assertThat(kept.length % 512).isZero();
        assertThat(Arrays.copyOfRange(kept, kept.length - 1024, kept.length)).containsOnly((byte) 0);
    }

    @Test
    void aRunThatLeftNoLogAndNoReportsHasTheTwoMembersEmpty(@TempDir Path root) {
        var fixture = SealFixture.of(root, SHOW);

        fixture.sealer().seal(fixture.job(false)).unwrap();
        var members = Tar.members(fixture.keptArchive());

        assertThat(members.keySet()).containsExactly("log", "reports.xml");
        assertThat(members.get("log")).isEmpty();
        assertThat(members.get("reports.xml")).isEmpty();
    }

    @Test
    void aLogLongerThanTheBoundIsCutToExactlyTheBoundKeepingItsEnd(@TempDir Path root) {
        var log = patterned(BOUND + 3);
        var fixture = SealFixture.of(root, SHOW).log(log);

        var sealed = fixture.sealer().seal(fixture.job(false));
        var member = Tar.members(fixture.keptArchive()).get("log");

        assertThat(sealed.isSuccess()).isTrue();
        assertThat(member).hasSize(BOUND);
        assertThat(member).isEqualTo(Arrays.copyOfRange(log, 3, log.length));
    }

    @Test
    void aLogOfExactlyTheBoundIsKeptWhole(@TempDir Path root) {
        var log = patterned(BOUND);
        var fixture = SealFixture.of(root, SHOW).log(log);

        fixture.sealer().seal(fixture.job(false)).unwrap();

        assertThat(Tar.members(fixture.keptArchive()).get("log")).isEqualTo(log);
    }

    @Test
    void anArchiveThatCannotBeKeptFailsTheSealAndNothingIsWrittenOrStopped(@TempDir Path root) throws Exception {
        var blocker = Files.writeString(root.resolve("not-a-directory"), "x");
        var fixture = SealFixture.of(root, SHOW).archivesAt(blocker);

        var sealed = fixture.sealer().seal(fixture.job(false));

        assertThat(FixtureCauses.of(sealed)).isInstanceOf(UnitError.ArchiveNotBuilt.class);
        assertThat(fixture.written).isEmpty();
        assertThat(fixture.events).doesNotContain("write", "stop");
    }

    /// The archive is kept before the record is written: a record write that fails still finds the archive on the disk, so a sealed
    /// record never exists without its archive.
    @Test
    void theArchiveIsKeptBeforeTheRecordIsWritten(@TempDir Path root) {
        var fixture = SealFixture.of(root, SHOW).log("tail\n".getBytes(StandardCharsets.UTF_8)).writeFails(Causes.cause("disk full").result());

        var sealed = fixture.sealer().seal(fixture.job(false));

        assertThat(sealed.isFailure()).isTrue();
        assertThat(Tar.members(fixture.keptArchive()).get("log")).isEqualTo("tail\n".getBytes(StandardCharsets.UTF_8));
    }

    /// A reader of POSIX ustar archives that is not the builder's: it checks the magic, the checksum and the sizes it reads.
    static final class Tar {
        static Map<String, byte[]> members(byte[] tar) {
            var found = new LinkedHashMap<String, byte[]>();
            var at = 0;

            while (at + 512 <= tar.length && tar[at] != 0) {
                var header = Arrays.copyOfRange(tar, at, at + 512);
                var size = Integer.parseInt(field(header, 124, 12), 8);

                assertThat(field(header, 257, 5)).isEqualTo("ustar");
                assertThat(Integer.parseInt(field(header, 148, 6), 8)).isEqualTo(checksum(header));
                found.put(field(header, 0, 100), Arrays.copyOfRange(tar, at + 512, at + 512 + size));
                at += 512 + (size + 511) / 512 * 512;
            }
            return found;
        }

        private static String field(byte[] header, int from, int length) {
            var text = new String(header, from, length, StandardCharsets.ISO_8859_1);
            var end = text.indexOf('\0');

            return (end < 0 ? text : text.substring(0, end)).trim();
        }

        private static int checksum(byte[] header) {
            var copy = header.clone();

            Arrays.fill(copy, 148, 156, (byte) ' ');
            var sum = 0;

            for (var value : copy) {
                sum += value & 0xff;
            }
            return sum;
        }
    }
}
