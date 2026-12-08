package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.DiskTicketBytes;
import org.pragmatica.temper.v2.agent.adapter.DiskTickets;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.adapter.HostDirectories;
import org.pragmatica.temper.v2.agent.adapter.SealedHashes;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;

/// #258: a ticket the host has proven settled is remembered, and read again by no later poll, for exactly as long as its directory is unchanged. The memory is keyed by the directory's modification time, which any file
/// created or removed in it moves, so the ack's removals, and a change by any other process, end it: the next poll reads the ticket as before. A ticket just read is a candidate, settled by the next poll that finds its directory's time unchanged.
class SettledTicketIsRememberedUntilItsDirectoryChangesTest {
    private static final String RECORD = "{\"record\":true}";

    private final AtomicInteger reads = new AtomicInteger();

    private record Book(DiskTickets files, DiskTicketBytes bytes) {}

    private Book over(Path tickets) {
        var disk = HostAdapters.rootedFiles(Path.of("/"));
        HostFiles counted = new HostFiles() {
            @Override
            public Result<Option<String>> find(String path) {
                reads.incrementAndGet();
                return disk.find(path);
            }

            @Override
            public Result<Boolean> present(String path) {
                reads.incrementAndGet();
                return disk.present(path);
            }
        };
        var files = DiskTickets.diskTickets(HostDirectories.rootedDirectories(Path.of("/")), counted, tickets.toString());

        return new Book(files, DiskTicketBytes.diskTicketBytes(files, counted, Path.of("/"), tickets.toString()));
    }

    private static TicketId id(String name) {
        return TicketId.ticketId(name).unwrap();
    }

    private static Path stored(Path tickets, String name) throws IOException {
        var dir = Files.createDirectories(tickets.resolve(name));

        Files.writeString(dir.resolve(BookPaths.DURABLE), "");
        Files.writeString(dir.resolve(BookPaths.SEALED), RECORD);
        Files.writeString(dir.resolve(UploadPaths.UPLOADED), "");
        Files.writeString(dir.resolve(UploadPaths.ARCHIVE), "tar");
        return aged(dir);
    }

    private static Path aged(Path dir) throws IOException {
        Files.setLastModifiedTime(dir, java.nio.file.attribute.FileTime.from(Instant.now().minusSeconds(60)));
        return dir;
    }

    private static void settledByTwoPolls(Book book) {
        book.bytes().refresh().unwrap();
        book.bytes().refresh().unwrap();
    }

    private static String sha256() throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(RECORD.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void aStoredTicket_isReadOnceAndThenListedWithItsHashFromMemory(@TempDir Path tickets) throws Exception {
        stored(tickets, "t00000000001");
        var book = over(tickets);

        book.bytes().refresh().unwrap();
        var afterFirst = reads.get();

        assertThat(afterFirst).as("the first poll reads the ticket").isPositive();
        book.bytes().refresh().unwrap();
        assertThat(book.bytes().settled(id("t00000000001"))).as("stored, uploaded, archive there, unchanged for a poll: only the ack is left").isTrue();
        assertThat(reads.get()).as("the second poll settles it without a read").isEqualTo(afterFirst);
        book.bytes().refresh().unwrap();
        assertThat(SealedHashes.sealedHashes(book.bytes()).unwrap()).extracting(sealed -> sealed.id().value() + ":" + sealed.hash()).containsExactly("t00000000001:" + sha256());
        assertThat(reads.get()).as("the next poll reads no file of the settled ticket").isEqualTo(afterFirst);
    }

    @Test
    void aCleanedTicket_isSettledAtItsDirectoryTime_andIsNotListedAsSealed(@TempDir Path tickets) throws Exception {
        var dir = aged(Files.createDirectories(tickets.resolve("t00000000002")));
        var book = over(tickets);

        settledByTwoPolls(book);
        assertThat(book.bytes().settled(id("t00000000002"))).isTrue();
        assertThat(book.bytes().acknowledgedAt(id("t00000000002")).unwrap()).isEqualTo(Files.getLastModifiedTime(dir).toInstant());
        assertThat(SealedHashes.sealedHashes(book.bytes()).unwrap()).isEmpty();
    }

    @Test
    void theAcksRemovals_endTheMemory_andTheTicketIsReadAgain(@TempDir Path tickets) throws Exception {
        var dir = stored(tickets, "t00000000003");
        var book = over(tickets);

        settledByTwoPolls(book);
        assertThat(book.bytes().settled(id("t00000000003"))).isTrue();
        Files.delete(dir.resolve(UploadPaths.ARCHIVE));
        Files.delete(dir.resolve(BookPaths.DURABLE));
        book.bytes().refresh().unwrap();
        assertThat(book.bytes().settled(id("t00000000003"))).as("a ticket whose directory changed is read again, and is no longer settled: its archive is gone").isFalse();
        assertThat(SealedHashes.sealedHashes(book.bytes()).unwrap()).as("read again, its durable marker is gone, so it is not listed").isEmpty();
    }

    @Test
    void aTicketChangedByAnotherProcess_isReadAgain(@TempDir Path tickets) throws Exception {
        var dir = aged(Files.createDirectories(tickets.resolve("t00000000004")));
        var book = over(tickets);

        settledByTwoPolls(book);
        assertThat(book.bytes().settled(id("t00000000004"))).isTrue();
        Files.writeString(dir.resolve(BookPaths.ACCEPT), "{}");
        book.bytes().refresh().unwrap();
        assertThat(book.bytes().settled(id("t00000000004"))).as("a file appeared in a cleaned ticket: it has work again").isFalse();
    }

    @Test
    void aTicketChangedBetweenTwoPolls_isNotSettledByTheSecond(@TempDir Path tickets) throws Exception {
        var dir = stored(tickets, "t00000000005");
        var book = over(tickets);

        book.bytes().refresh().unwrap();
        Files.writeString(dir.resolve(BookPaths.UNIT), "x");
        book.bytes().refresh().unwrap();
        assertThat(book.bytes().settled(id("t00000000005"))).as("its directory moved after it was read: the reading is not trusted").isFalse();
    }

    @Test
    void aListingIsSharedByTheReadsOfOnePoll_andReadAgainByTheNext(@TempDir Path tickets) throws Exception {
        stored(tickets, "t00000000006");
        var book = over(tickets);

        book.files().refresh().unwrap();
        Files.createDirectories(tickets.resolve("t00000000007"));
        assertThat(book.files().tickets().unwrap()).as("the poll's listing does not change under it").extracting(TicketId::value).containsExactly("t00000000006");
        book.files().refresh().unwrap();
        assertThat(book.files().tickets().unwrap()).extracting(TicketId::value).containsExactly("t00000000006", "t00000000007");
    }

    @Test
    void aDirectoryThisAgentCreates_isInThePollsListingAtOnce(@TempDir Path tickets) throws Exception {
        stored(tickets, "t00000000008");
        var book = over(tickets);

        book.files().refresh().unwrap();
        Files.createDirectories(tickets.resolve("t00000000009"));
        book.files().created(id("t00000000009"));
        assertThat(book.files().tickets().unwrap()).extracting(TicketId::value).containsExactly("t00000000008", "t00000000009");
        assertThat(book.files().settled(id("t00000000009"))).isFalse();
    }

    /// Mutant m4 ("drop the new-ticket insert"): a poll's offer is accepted through the production creation the agent wires (`AgentMain`: `DiskTickets.noting(DiskTicketCreation)`), and the listing of that same poll holds the new ticket at once.
    /// A real offer cannot be driven through `CountedPoll`: the production book's accept runs `temper-terms`, which the fixtures' runner does not stand in for [guess]; what would settle it: a terms stand-in in the poll fixtures.
    @Test
    void aTicketCreatedByTheProductionCreation_isInThePollsListingAtOnce(@TempDir Path tickets) throws Exception {
        stored(tickets, "t00000000008");
        var book = over(tickets);

        book.files().refresh().unwrap();
        book.files().noting(org.pragmatica.temper.v2.agent.adapter.DiskTicketCreation.diskTicketCreation(tickets)).create(id("t00000000009"), BookPaths.ACCEPT, "{}").unwrap();
        assertThat(book.files().tickets().unwrap()).extracting(TicketId::value).containsExactly("t00000000008", "t00000000009");
    }

    @Test
    void withoutARefresh_everyListingIsRead(@TempDir Path tickets) throws Exception {
        var book = over(tickets);

        assertThat(book.files().tickets().unwrap()).isEmpty();
        Files.createDirectories(tickets.resolve("t00000000010"));
        assertThat(book.files().tickets().unwrap()).extracting(TicketId::value).containsExactly("t00000000010");
    }
}
