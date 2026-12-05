package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.adapter.DiskRecordWriter;
import org.pragmatica.temper.v2.agent.adapter.DiskRecordWriter.Channel;
import org.pragmatica.temper.v2.agent.adapter.SealedHashes;
import org.pragmatica.temper.v2.agent.book.RecordBytes;
import org.pragmatica.temper.v2.agent.book.UnitStop;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.unit.UnitError;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Sealed;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Unit.unit;

/// C-V211E, durable before reported: a record is reported sealed (to `SealedHashes`, to the book, to the poll, to `release`) only
/// after its file force AND its directory sync both succeeded; its existence alone proves neither. Failure input (a): the
/// directory sync fails once, then the agent crashes (a new `Sealer` and `SealedHashes` over the same disk). Failure input (b): the
/// directory sync fails once, then the retry succeeds. The retry re-forces the file and re-syncs the directory (a sync that
/// returned an I/O error is not reliably retryable) and only then reports sealed, once.
class SealedOnlyWhenDurableTest {
    private static final String ENDED = UnitShowFixture.ended("success", "exited", 0);

    /// The real files and channels; the force of a directory fails for the first `failures` of them; every force and stop is logged.
    private static DiskRecordWriter.Opener directoryForceFailsTimes(int failures, List<String> log) {
        var failed = new AtomicInteger();

        return file -> Files.isDirectory(file)
                       ? Result.success(directory(file, failed.getAndIncrement() < failures, log))
                       : logged(file, log);
    }

    private static Channel directory(Path directory, boolean fails, List<String> log) {
        return new Channel() {
            @Override
            public Result<Unit> force() {
                log.add(fails ? "force-dir-fails" : "force-dir");
                return fails
                       ? HostError.Unreadable.unreadable(directory.toString(), "I/O error").result()
                       : Result.success(unit());
            }

            @Override
            public Result<Unit> close() {
                return Result.success(unit());
            }
        };
    }

    private static Result<Channel> logged(Path file, List<String> log) {
        return DiskRecordWriter.channels().open(file).map(real -> new Channel() {
            @Override
            public Result<Unit> force() {
                log.add("force-file:" + file.getFileName().toString().replaceAll("\\.[0-9a-f-]{36}\\.tmp$", ".tmp"));
                return real.force();
            }

            @Override
            public Result<Unit> close() {
                return real.close();
            }
        });
    }

    private static UnitStop stopLogged(List<String> log) {
        return id -> {
            log.add("stop");
            return Result.success(unit());
        };
    }

    /// The ticket directories live in `dir/tickets`; the fake host's files sit beside them in `dir/host`, never among the tickets.
    private static Path tickets(Path dir) {
        return dir.resolve("tickets");
    }

    private static SealFixture failingOnce(Path dir, List<String> log) throws Exception {
        Files.createDirectories(tickets(dir).resolve("t00000000001"));
        return SealFixture.of(dir.resolve("host"), ENDED)
                          .onDisk(tickets(dir), directoryForceFailsTimes(1, log))
                          .stopWith(stopLogged(log));
    }

    private static String sha256(Path file) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
    }

    private static List<String> jsonFiles(Path ticket) throws Exception {
        try (Stream<Path> files = Files.list(ticket)) {
            return files.map(path -> path.getFileName().toString()).filter(name -> name.endsWith(".json")).sorted().toList();
        }
    }

    @Test
    void aRecordWhoseDirectorySyncFailedIsNeverReportedSealedAfterTheAgentCrashes(@TempDir Path dir) throws Exception {
        var log = new ArrayList<String>();
        var first = failingOnce(dir, log);
        assertThat(first.sealer().seal(first.job(false)).isFailure()).isTrue();

        var restarted = SealFixture.of(dir.resolve("host-restarted"), ENDED).onDisk(tickets(dir));
        var released = restarted.sealer().release(SealFixture.TICKET);

        assertThat(SealedHashes.sealedHashes(new DiskTickets(tickets(dir))).unwrap()).isEmpty();
        assertThat(BookStores.jsonStore(new DiskTickets(tickets(dir))).sealed(SealFixture.TICKET).unwrap()).isFalse();
        assertThat(UnitFixture.causeOf(released)).isInstanceOf(UnitError.NotSealed.class);
        assertThat(restarted.events).doesNotContain("stop");
        assertThat(log).doesNotContain("stop");
    }

    @Test
    void aRecordLinkedButNotSyncedIsNotListedBySealedHashes(@TempDir Path dir) throws Exception {
        Files.createDirectories(tickets(dir).resolve("t00000000001"));
        var raw = "{\"linked\":true}".getBytes(StandardCharsets.UTF_8);

        var written = DiskRecordWriter.diskRecordWriter(tickets(dir), directoryForceFailsTimes(1, new ArrayList<>()))
                                      .write(SealFixture.TICKET, RecordBytes.recordBytes(raw, "unused"));

        assertThat(written.isFailure()).isTrue();
        assertThat(Files.readAllBytes(tickets(dir).resolve("t00000000001").resolve("record.json"))).isEqualTo(raw);
        assertThat(SealedHashes.sealedHashes(new DiskTickets(tickets(dir))).unwrap()).isEmpty();
    }

    @Test
    void theRetryAfterAFailedDirectorySyncReForcesTheFileAndTheDirectoryAndReportsSealedOnceAfterThem(@TempDir Path dir) throws Exception {
        var log = new ArrayList<String>();
        var fixture = failingOnce(dir, log);
        var sealer = fixture.sealer();
        assertThat(sealer.seal(fixture.job(false)).isFailure()).isTrue();
        assertThat(log).doesNotContain("stop");
        var before = log.size();

        var retry = sealer.seal(fixture.job(false));
        assertThat(retry.isSuccess()).as("the retry of the seal: %s", retry).isTrue();
        var sealed = retry.unwrap();

        var ticket = tickets(dir).resolve("t00000000001");
        assertThat(sealed).isEqualTo(Sealed.sealed(SealFixture.TICKET, sha256(ticket.resolve("record.json"))));
        assertThat(log.subList(before, log.size())).containsExactly("force-file:record.json", "force-dir", "stop");
        assertThat(jsonFiles(ticket)).containsExactly("record.json");
        assertThat(SealedHashes.sealedHashes(new DiskTickets(tickets(dir))).unwrap()).containsExactly(sealed);
        assertThat(UnitFixture.causeOf(sealer.seal(fixture.job(false)))).isInstanceOf(UnitError.AlreadySealed.class);
        assertThat(log.stream().filter("stop"::equals).count()).isEqualTo(1);
    }

    @Test
    void aRetryWhoseDirectorySyncFailsAgainIsNotSealedAndStopsNothing(@TempDir Path dir) throws Exception {
        var log = new ArrayList<String>();
        Files.createDirectories(tickets(dir).resolve("t00000000001"));
        var fixture = SealFixture.of(dir.resolve("host"), ENDED)
                                 .onDisk(tickets(dir), directoryForceFailsTimes(2, log))
                                 .stopWith(stopLogged(log));
        var sealer = fixture.sealer();
        sealer.seal(fixture.job(false));

        var retry = sealer.seal(fixture.job(false));

        assertThat(retry.isFailure()).isTrue();
        assertThat(log).doesNotContain("stop");
        assertThat(SealedHashes.sealedHashes(new DiskTickets(tickets(dir))).unwrap()).isEmpty();
    }
}
