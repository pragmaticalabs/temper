package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.Quarantine;
import org.pragmatica.temper.v2.agent.guard.Alarm;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.upload.RecordAnswer;
import org.pragmatica.temper.v2.agent.upload.RecordTransport;
import org.pragmatica.temper.v2.agent.upload.RecordUploader;
import org.pragmatica.temper.v2.agent.upload.UploadBuffer;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// A ticket directory on a real disk, a controller that answers a script, and the uploader over both: the record is the file's own
/// bytes, the disk is the buffer, the transport sees exactly what would go on the wire. Single-threaded: plain lists.
final class UploadFixture {
    static final TicketId ID = TicketId.fromWire("t00000000001");

    /// One call of the transport: the ticket, the record's bytes and the archive, as the uploader handed them over.
    record Put(TicketId id, byte[] record, byte[] archive) {}

    final Path dir;
    final DiskTickets files;
    final UploadBuffer buffer;
    final List<Put> puts = new ArrayList<>();
    final List<Alarm> alarms = new ArrayList<>();
    private final Deque<Result<RecordAnswer>> script = new ArrayDeque<>();

    private UploadFixture(Path dir) {
        this.dir = dir;
        this.files = new DiskTickets(dir);
        this.buffer = OnDiskBuffer.over(dir);
    }

    static UploadFixture under(Path dir) {
        return new UploadFixture(dir);
    }

    /// The ticket's directory holds this file, exactly these bytes.
    UploadFixture file(TicketId id, String name, byte[] content) throws Exception {
        Files.createDirectories(dir.resolve(id.value()));
        Files.write(dir.resolve(id.value()).resolve(name), content);
        return this;
    }

    UploadFixture file(String name, String content) throws Exception {
        return file(ID, name, content.getBytes(StandardCharsets.UTF_8));
    }

    /// A sealed record that is valid JSON but not what the mapper would write: the whitespace is the file's own, so a client that
    /// parses and writes the record again sends other bytes than the file holds.
    static byte[] untidyRecord(byte[] sealed) {
        var text = new String(sealed, StandardCharsets.UTF_8);

        return ("  \n" + text.replace(",\"", " ,\n   \"") + " \n").getBytes(StandardCharsets.UTF_8);
    }

    /// The tar the seal kept, as far as the upload is concerned: opaque bytes, which are not the record's.
    static final byte[] ARCHIVE = "the archive's own bytes, not a record".getBytes(StandardCharsets.UTF_8);

    /// A sealed ticket: its record, the archive the seal kept beside it, and the durable marker (`record.durable`) the writer makes
    /// last: a ticket is sealed, and listed in the poll's `sealed`, only with it.
    UploadFixture sealedWith(byte[] record) throws Exception {
        return file(ID, "archive.tar", ARCHIVE).file(ID, "record.json", record).file(ID, BookPaths.DURABLE, new byte[0]);
    }

    /// The controller's next answers, in order: an `Integer` is a status, a `RecordAnswer` a status with its reason, a `Cause` a failure to talk. The last one repeats.
    UploadFixture answers(Object... next) {
        for (var answer : next) {
            script.add(switch (answer) {
                case Cause cause -> cause.<RecordAnswer> result();
                case RecordAnswer named -> Result.success(named);
                default -> Result.success(RecordAnswer.recordAnswer((Integer) answer));
            });
        }
        return this;
    }

    RecordTransport transport() {
        return this::put;
    }

    RecordUploader uploader() {
        return RecordUploader.recordUploader(files, buffer, transport(), alarms::add);
    }

    RecordUploader uploader(RecordTransport transport) {
        return RecordUploader.recordUploader(files, buffer, transport, alarms::add);
    }

    /// The quarantine beside the tickets directory, made on first use.
    Quarantine quarantine() {
        return Quarantine.quarantine(dir, dir.resolveSibling("quarantine"));
    }

    byte[] onDisk(TicketId id, String name) throws Exception {
        return Files.readAllBytes(dir.resolve(id.value()).resolve(name));
    }

    boolean has(TicketId id, String name) {
        return Files.isRegularFile(dir.resolve(id.value()).resolve(name));
    }

    private Result<RecordAnswer> put(TicketId id, byte[] record, byte[] archive) {
        puts.add(new Put(id, record, archive));

        return script.size() > 1
               ? script.poll()
               : script.peek();
    }
}
