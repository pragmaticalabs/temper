package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicInteger;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.adapter.DiskRecordWriter;
import org.pragmatica.temper.v2.agent.adapter.RecordEncoding;
import org.pragmatica.temper.v2.agent.adapter.SealedHashes;
import org.pragmatica.temper.v2.agent.book.RecordBytes;
import org.pragmatica.temper.v2.agent.book.RecordCodec;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Sealed;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// The LEVEL A invariant of the record write (IB4, D1005): the hash `sealed[{id,hash}]` carries is the sha-256 of the bytes of
/// `record.json` on disk. The record is serialised once; the hash is of those bytes; the writer puts those bytes on the disk. A
/// codec whose every call answers differently makes a second serialisation between the hash and the write show as two hashes.
class SealedHashIsTheFilesHashTest {
    private static final String ENDED = UnitShowFixture.ended("exit-code", "exited", 2);

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    /// The production codec's bytes with the call number appended, and the hash of the bytes it returns: honest per call, different
    /// across calls.
    private static final class Counting implements RecordCodec {
        final AtomicInteger calls = new AtomicInteger();

        @Override
        public Result<RecordBytes> encode(TicketRecord record) {
            var call = calls.incrementAndGet();

            return RecordEncoding.jsonCodec()
                                 .encode(record)
                                 .map(bytes -> numbered(bytes, call));
        }

        private static RecordBytes numbered(RecordBytes bytes, int call) {
            var text = new String(bytes.bytes(), StandardCharsets.UTF_8) + "\n// call " + call + "\n";
            var made = text.getBytes(StandardCharsets.UTF_8);

            return RecordBytes.recordBytes(made, hashOf(made));
        }

        private static String hashOf(byte[] made) {
            try {
                return sha256(made);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
    }

    @Test
    void theHashTheSealReportsIsTheSha256OfTheBytesOnDisk(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve("t00000000001"));
        var fixture = SealFixture.of(dir.resolve("host"), ENDED).onDisk(dir);

        var sealed = fixture.sealer().seal(fixture.job(false)).unwrap();

        var onDisk = Files.readAllBytes(dir.resolve("t00000000001").resolve("record.json"));
        assertThat(sealed.hash()).isEqualTo(sha256(onDisk));
    }

    @Test
    void aSecondSerialisationBetweenTheHashAndTheWriteWouldShowAsTwoHashes(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve("t00000000001"));
        var codec = new Counting();
        var fixture = SealFixture.of(dir.resolve("host"), ENDED).codec(codec).onDisk(dir);

        var sealed = fixture.sealer().seal(fixture.job(false)).unwrap();

        assertThat(codec.calls.get()).isEqualTo(1);
        assertThat(sealed.hash()).isEqualTo(sha256(Files.readAllBytes(dir.resolve("t00000000001").resolve("record.json"))));
    }

    @Test
    void theProductionCodecHashesTheBytesItReturnsAndTheyReadBackAsTheRecord(@TempDir Path dir) throws Exception {
        var fixture = SealFixture.of(dir, ENDED);
        fixture.sealer().seal(fixture.job(false)).unwrap();
        var bytes = fixture.written.getFirst();

        assertThat(bytes.hash()).isEqualTo(sha256(bytes.bytes()));
        assertThat(BookStores.MAPPER.readString(new String(bytes.bytes(), StandardCharsets.UTF_8), TicketRecord.class).unwrap().id()).isEqualTo(SealFixture.TICKET);
    }

    @Test
    void thePollsSealedListCarriesTheHashOfEachRecordOnDiskAndNoUnsealedTicket(@TempDir Path dir) throws Exception {
        var book = dir.resolve("tickets");
        Files.createDirectories(book.resolve("t00000000001"));
        Files.createDirectories(book.resolve("t00000000002"));
        var fixture = SealFixture.of(dir.resolve("host"), ENDED).onDisk(book);
        var sealed = fixture.sealer().seal(fixture.job(false)).unwrap();

        var listed = SealedHashes.sealedHashes(new DiskTickets(book)).unwrap();

        assertThat(listed).containsExactly(Sealed.sealed(SealFixture.TICKET, sealed.hash()));
    }

    /// The production path with no seal in between: the bytes `DiskRecordWriter` publishes are the bytes `SealedHashes` hashes.
    @Test
    void whatTheWriterPublishedIsHashedAsExactlyTheBytesItGot(@TempDir Path dir) throws Exception {
        var raw = new byte[]{'{', '"', 'a', '"', ':', '"', (byte) 0xFF, (byte) 0xC3, '"', '}', '\r', '\n'};
        Files.createDirectories(dir.resolve("t00000000001"));

        DiskRecordWriter.diskRecordWriter(dir).write(SealFixture.TICKET, RecordBytes.recordBytes(raw, "unused")).unwrap();

        assertThat(SealedHashes.sealedHashes(new DiskTickets(dir)).unwrap()).containsExactly(Sealed.sealed(SealFixture.TICKET, sha256(raw)));
    }

    /// A file whose bytes are not valid UTF-8, or that opens with a BOM, hashes as the file: a text read back and re-encoded would
    /// turn the malformed byte into U+FFFD and could drop the BOM.
    @Test
    void theHashIsOfTheFilesBytesWhateverTheyAre(@TempDir Path dir) throws Exception {
        var malformed = new byte[]{'{', '"', 'a', '"', ':', '"', (byte) 0xFF, (byte) 0xC3, '"', '}'};
        var bom = new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, '{', '}', '\r', '\n'};
        Files.createDirectories(dir.resolve("t00000000001"));
        Files.createDirectories(dir.resolve("t00000000002"));
        Files.write(dir.resolve("t00000000001").resolve("record.json"), malformed);
        Files.write(dir.resolve("t00000000002").resolve("record.json"), bom);
        Files.write(dir.resolve("t00000000001").resolve("record.durable"), new byte[0]);
        Files.write(dir.resolve("t00000000002").resolve("record.durable"), new byte[0]);

        var listed = SealedHashes.sealedHashes(new DiskTickets(dir)).unwrap();

        assertThat(listed).containsExactlyInAnyOrder(Sealed.sealed(FakeTickets.id("t00000000001"), sha256(malformed)),
                                                     Sealed.sealed(FakeTickets.id("t00000000002"), sha256(bom)));
    }

    @Test
    void aRecordWithoutTheDurableMarkerIsNotListedAndAMarkerWithoutARecordFailsTheList() {
        var recordOnly = FakeTickets.empty().file("t00000000001", "record.json", "{}");
        var markerOnly = FakeTickets.empty().file("t00000000001", "record.durable", "");

        assertThat(SealedHashes.sealedHashes(recordOnly).unwrap()).isEmpty();
        assertThat(SealedHashes.sealedHashes(markerOnly).isFailure()).isTrue();
    }

    @Test
    void aRecordThatCannotBeReadIsAFailureNotAMissingEntry() {
        var tickets = FakeTickets.empty().sealed("t00000000001").unreadable("t00000000001", "record.json");

        assertThat(SealedHashes.sealedHashes(tickets).isFailure()).isTrue();
        assertThat(SealedHashes.sealedHashes(FakeTickets.empty().bare("t00000000001")).unwrap()).isEmpty();
    }
}
