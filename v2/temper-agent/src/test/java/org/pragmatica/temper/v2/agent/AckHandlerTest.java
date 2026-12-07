package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.adapter.SealedHashes;
import org.pragmatica.temper.v2.agent.upload.AckHandler;
import org.pragmatica.temper.v2.agent.upload.UploadBuffer;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.pragmatica.temper.v2.agent.UploadFixture.ID;
import static org.assertj.core.api.Assertions.assertThat;


/// Package RP-A item 10d, the answer's `acks[]`: an ack deletes the buffer of a ticket this host sealed and was told is stored, and
/// only of that ticket. The record goes last; an ack for any other ticket deletes nothing and is logged.
class AckHandlerTest {
    private static final byte[] SEALED = "{\"id\":\"t00000000001\"}".getBytes(StandardCharsets.UTF_8);

    private final List<String> logged = new ArrayList<>();

    private AckHandler handler(UploadFixture fixture) {
        return AckHandler.ackHandler(fixture.buffer, logged::add);
    }

    private static UploadFixture buffered(Path dir) throws Exception {
        return UploadFixture.under(dir)
                            .sealedWith(SEALED)
                            .file("accept.json", "{}")
                            .file("grant.json", "{}")
                            .file("log-tail.txt", "tail")
                            .file("reports.xml", "<r/>");
    }

    @Test
    void anAckForAStoredRecordDeletesTheRecordAndTheArchive(@TempDir Path dir) throws Exception {
        var fixture = buffered(dir).answers(201);

        fixture.uploader().upload(ID).unwrap();
        handler(fixture).acknowledge(List.of(ID)).unwrap();
        assertThat(fixture.has(ID, "record.json")).isFalse();
        assertThat(fixture.has(ID, "archive.tar")).isFalse();
        assertThat(fixture.has(ID, "log-tail.txt")).isFalse();
        assertThat(fixture.has(ID, "reports.xml")).isFalse();
        assertThat(fixture.has(ID, "accept.json")).isFalse();
        assertThat(fixture.has(ID, "grant.json")).isFalse();
        assertThat(fixture.has(ID, "uploaded")).isFalse();
    }

    @Test
    void anAckLeavesNoDurableMarkerWithoutItsRecord_soTheNextSealedListStillReads(@TempDir Path dir) throws Exception {
        var fixture = buffered(dir).answers(201);

        fixture.uploader().upload(ID).unwrap();
        handler(fixture).acknowledge(List.of(ID)).unwrap();

        assertThat(fixture.has(ID, "record.durable")).isFalse();
        assertThat(SealedHashes.sealedHashes(fixture.files).unwrap()).isEmpty();
    }

    @Test
    void anAckForARecordTheControllerAnsweredOkForIsDeletedToo(@TempDir Path dir) throws Exception {
        var fixture = buffered(dir).answers(200);

        fixture.uploader().upload(ID).unwrap();
        handler(fixture).acknowledge(List.of(ID)).unwrap();
        assertThat(fixture.has(ID, "record.json")).isFalse();
    }

    @Test
    void anAckForARecordThatWasNeverAnsweredStoredDeletesNothing(@TempDir Path dir) throws Exception {
        var fixture = buffered(dir);

        handler(fixture).acknowledge(List.of(ID)).unwrap();
        assertThat(fixture.has(ID, "record.json")).isTrue();
        assertThat(fixture.has(ID, "archive.tar")).isTrue();
        assertThat(fixture.has(ID, "log-tail.txt")).isTrue();
        assertThat(logged).hasSize(1);
        assertThat(logged.getFirst()).contains("t00000000001");
    }

    @Test
    void aRefusedUploadIsNotDeletedByAnAck(@TempDir Path dir) throws Exception {
        var fixture = buffered(dir).answers(409);

        fixture.uploader().upload(ID);
        handler(fixture).acknowledge(List.of(ID)).unwrap();
        assertThat(fixture.has(ID, "record.json")).isTrue();
        assertThat(fixture.onDisk(ID, "record.json")).isEqualTo(SEALED);
    }

    @Test
    void anAckForAnUnknownTicketDeletesNothingAndIsLogged(@TempDir Path dir) throws Exception {
        var fixture = buffered(dir).answers(201);

        fixture.uploader().upload(ID).unwrap();
        var other = TicketId.fromWire("t00000000009");

        handler(fixture).acknowledge(List.of(other)).unwrap();
        assertThat(fixture.has(ID, "record.json")).isTrue();
        assertThat(logged).hasSize(1);
        assertThat(logged.getFirst()).contains("t00000000009");
    }

    @Test
    void anAckRepeatedAfterTheDeletionIsHarmless(@TempDir Path dir) throws Exception {
        var fixture = buffered(dir).answers(201);

        fixture.uploader().upload(ID).unwrap();
        handler(fixture).acknowledge(List.of(ID)).unwrap();
        var again = handler(fixture).acknowledge(List.of(ID));

        assertThat(again.isSuccess()).isTrue();
        assertThat(fixture.has(ID, "record.json")).isFalse();
    }

    @Test
    void theRemovalsAreInTheDocumentedOrder(@TempDir Path dir) throws Exception {
        var fixture = buffered(dir).answers(201);

        fixture.uploader().upload(ID).unwrap();
        var order = new ArrayList<String>();
        UploadBuffer spy = new UploadBuffer() {
            @Override
            public Result<Unit> markUploaded(TicketId id) {
                return fixture.buffer.markUploaded(id);
            }

            @Override
            public Result<Boolean> uploaded(TicketId id) {
                return fixture.buffer.uploaded(id);
            }

            @Override
            public Result<List<TicketId>> cleaning() {
                return fixture.buffer.cleaning();
            }

            @Override
            public Result<Unit> remove(TicketId id, String file) {
                order.add(file);

                return fixture.buffer.remove(id, file);
            }
        };

        AckHandler.ackHandler(spy, logged::add).acknowledge(List.of(ID)).unwrap();
        assertThat(order).containsExactly("archive.tar", "log-tail.txt", "reports.xml", "accept.json", "grant.json", "record.durable", "record.json", "uploaded");
    }

    @Test
    void aFailedRemovalKeepsTheRecordAndStopsThatTicketsDeletion(@TempDir Path dir) throws Exception {
        var fixture = buffered(dir).answers(201);

        fixture.uploader().upload(ID).unwrap();
        var down = Causes.cause("disk down");
        UploadBuffer failing = new UploadBuffer() {
            @Override
            public Result<Unit> markUploaded(TicketId id) {
                return fixture.buffer.markUploaded(id);
            }

            @Override
            public Result<Boolean> uploaded(TicketId id) {
                return fixture.buffer.uploaded(id);
            }

            @Override
            public Result<List<TicketId>> cleaning() {
                return fixture.buffer.cleaning();
            }

            @Override
            public Result<Unit> remove(TicketId id, String file) {
                return file.equals("accept.json")
                       ? down.result()
                       : fixture.buffer.remove(id, file);
            }
        };
        var result = AckHandler.ackHandler(failing, logged::add).acknowledge(List.of(ID));

        assertThat(FixtureCauses.of(result).message()).contains("disk down");
        assertThat(fixture.has(ID, "record.json")).isTrue();
    }

    @Test
    void oneTicketsFailureDoesNotStopTheOthers(@TempDir Path dir) throws Exception {
        var fixture = buffered(dir).answers(201);
        var second = TicketId.fromWire("t00000000002");

        fixture.file(second, "record.json", SEALED);
        fixture.uploader().upload(ID).unwrap();
        fixture.buffer.markUploaded(second).unwrap();
        var down = Causes.cause("disk down");
        UploadBuffer failing = new UploadBuffer() {
            @Override
            public Result<Unit> markUploaded(TicketId id) {
                return fixture.buffer.markUploaded(id);
            }

            @Override
            public Result<Boolean> uploaded(TicketId id) {
                return fixture.buffer.uploaded(id);
            }

            @Override
            public Result<List<TicketId>> cleaning() {
                return fixture.buffer.cleaning();
            }

            @Override
            public Result<Unit> remove(TicketId id, String file) {
                return id.equals(ID)
                       ? down.result()
                       : fixture.buffer.remove(id, file);
            }
        };
        var result = AckHandler.ackHandler(failing, logged::add).acknowledge(List.of(ID, second));

        assertThat(result.isFailure()).isTrue();
        assertThat(fixture.has(second, "record.json")).isFalse();
        assertThat(fixture.has(ID, "record.json")).isTrue();
    }
}
