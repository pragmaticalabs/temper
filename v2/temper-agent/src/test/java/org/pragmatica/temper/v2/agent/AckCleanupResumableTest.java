package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.adapter.SealedHashes;
import org.pragmatica.temper.v2.agent.upload.AckHandler;
import org.pragmatica.temper.v2.agent.upload.UploadBuffer;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.pragmatica.temper.v2.agent.UploadFixture.ID;
import static org.assertj.core.api.Assertions.assertThat;


/// C-V233-R1 item 1: the post-ack cleanup is resumable from ANY crash point. Every delete step of the cleanup is made to be the one
/// that fails (the process stops there: step `k` of the order is the first that does not happen); the agent restarts (a new handler
/// over the same disk) and the next ack, or the next answer with no ack at all, completes the cleanup: nothing of the ticket is left,
/// nothing alarms, and no state on the way makes the poll's sealed list, or an upload, fail.
class AckCleanupResumableTest {
    private static final byte[] SEALED = "{\"id\":\"t00000000001\"}".getBytes(StandardCharsets.UTF_8);
    private static final int STEPS = 8;

    private final List<String> logged = new ArrayList<>();

    /// The disk stops answering after `allowed` removals: the process that was cleaning is gone.
    private static UploadBuffer crashingAfter(UploadBuffer inner, int allowed, List<String> removed) {
        return new UploadBuffer() {
            @Override
            public Result<Unit> markUploaded(TicketId id) {
                return inner.markUploaded(id);
            }

            @Override
            public Result<Boolean> uploaded(TicketId id) {
                return inner.uploaded(id);
            }

            @Override
            public Result<List<TicketId>> cleaning() {
                return inner.cleaning();
            }

            @Override
            public Result<Unit> remove(TicketId id, String file) {
                return removed.size() >= allowed
                       ? Causes.cause("crash before " + file).result()
                       : record(inner.remove(id, file), removed, file);
            }
        };
    }

    private static Result<Unit> record(Result<Unit> done, List<String> removed, String file) {
        removed.add(file);
        return done;
    }

    private static UploadFixture stored(Path dir) throws Exception {
        var fixture = UploadFixture.under(dir)
                                   .sealedWith(SEALED)
                                   .file("accept.json", "{}")
                                   .file("grant.json", "{}")
                                   .file("log-tail.txt", "tail")
                                   .file("reports.xml", "<r/>")
                                   .answers(201);

        fixture.uploader().upload(ID).unwrap();
        return fixture;
    }

    /// The cleanup that crashed after `done` removals, on a disk that then stays as it was left.
    private UploadFixture crashedAfter(Path dir, int done) throws Exception {
        var fixture = stored(dir);
        var crashed = AckHandler.ackHandler(crashingAfter(fixture.buffer, done, new ArrayList<>()), logged::add)
                                .acknowledge(List.of(ID));

        assertThat(crashed.isFailure()).isTrue();
        return fixture;
    }

    private static List<String> left(Path dir) throws Exception {
        try (var names = Files.list(dir.resolve(ID.value()))) {
            return names.map(path -> path.getFileName().toString()).sorted().toList();
        }
    }

    static Stream<Integer> crashPoints() {
        return IntStream.range(0, STEPS).boxed();
    }

    static Stream<Integer> crashPointsAfterTheFirstStep() {
        return IntStream.range(1, STEPS).boxed();
    }

    @ParameterizedTest(name = "crash after {0} removals: the next ack completes the cleanup")
    @MethodSource("crashPoints")
    void theNextAckCompletesTheCleanup(int done, @TempDir Path dir) throws Exception {
        var fixture = crashedAfter(dir, done);
        var restarted = AckHandler.ackHandler(fixture.buffer, logged::add).acknowledge(List.of(ID));

        assertThat(restarted.isSuccess()).isTrue();
        assertThat(left(dir)).isEmpty();
        assertThat(fixture.alarms).isEmpty();
    }

    @ParameterizedTest(name = "crash after {0} removals: the next answer, with no ack in it, completes the cleanup")
    @MethodSource("crashPointsAfterTheFirstStep")
    void theNextAnswerWithoutAnAckCompletesTheCleanup(int done, @TempDir Path dir) throws Exception {
        var fixture = crashedAfter(dir, done);
        var restarted = AckHandler.ackHandler(fixture.buffer, logged::add).acknowledge(List.of());

        assertThat(restarted.isSuccess()).isTrue();
        assertThat(left(dir)).isEmpty();
    }

    @ParameterizedTest(name = "crash after {0} removals: the poll's sealed list still reads (a pin: it held before)")
    @MethodSource("crashPoints")
    void atEveryCrashPointThePollsSealedListStillReads(int done, @TempDir Path dir) throws Exception {
        crashedAfter(dir, done);

        assertThat(SealedHashes.sealedHashes(new DiskTickets(dir)).isSuccess()).isTrue();
    }

    @ParameterizedTest(name = "crash after {0} removals: an upload of the ticket is neither a failure nor an alarm")
    @MethodSource("crashPointsAfterTheFirstStep")
    void atEveryCrashPointAnUploadNeitherFailsNorAlarms(int done, @TempDir Path dir) throws Exception {
        var fixture = crashedAfter(dir, done);
        var sent = fixture.puts.size();
        var again = fixture.uploader().upload(ID);

        assertThat(again.isSuccess()).isTrue();
        assertThat(fixture.alarms).isEmpty();
        assertThat(fixture.puts).hasSize(sent);
    }

    @Test
    void anUploadedTicketWithItsArchiveIsNotSweptBeforeItsAck_aPin(@TempDir Path dir) throws Exception {
        var fixture = stored(dir);

        AckHandler.ackHandler(fixture.buffer, logged::add).acknowledge(List.of()).unwrap();
        assertThat(fixture.has(ID, "record.json")).isTrue();
        assertThat(fixture.has(ID, "archive.tar")).isTrue();
        assertThat(fixture.has(ID, "uploaded")).isTrue();
    }

    @Test
    void theMarkOfTheStoredRecordIsRemovedLast_andTheDurableMarkerBeforeTheRecord(@TempDir Path dir) throws Exception {
        var fixture = stored(dir);
        var removed = new ArrayList<String>();

        AckHandler.ackHandler(crashingAfter(fixture.buffer, STEPS, removed), logged::add).acknowledge(List.of(ID)).unwrap();
        assertThat(removed).hasSize(STEPS);
        assertThat(removed.getLast()).isEqualTo("uploaded");
        assertThat(removed.indexOf("record.durable")).isLessThan(removed.indexOf("record.json"));
    }
}
