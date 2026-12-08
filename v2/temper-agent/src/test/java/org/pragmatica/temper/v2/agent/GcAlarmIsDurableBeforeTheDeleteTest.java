package org.pragmatica.temper.v2.agent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.DiskTickets;
import org.pragmatica.temper.v2.agent.adapter.GcWorker;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.adapter.HostDirectories;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.unit.TicketAlarm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/// #286 follow-up (b), C-V2-GC-LIMITS: `result-lost` is the one alarm about a result that exists nowhere else once the ticket is deleted, so the alarm must be DURABLE BEFORE the delete. The collection runs on its own worker and the
/// poll thread reads its outcome later (`GcWorker.collect`): a process that dies between the two (here: a worker that finished and is never `collect`ed, then a second worker over the same root, which is the restart) owed the alarm
/// and, with the alarm held in memory only, never raised it. Dedup key: the record `gc-alarms/<step>.<ticket>`, one per step and ticket; the alarm is delivered once per record, and once the record is removed it is not delivered again.
/// FAILING INPUTS: the crash after the delete; a record directory that cannot be read; and a record that cannot be written into a readable directory, which must stop the delete.
class GcAlarmIsDurableBeforeTheDeleteTest {
    private static final String ID = "t10000000001";
    private static final Duration PAST = Duration.ofDays(30);

    private static void unstoredSealedTicket(Path root) throws Exception {
        var ticket = Files.createDirectories(root.resolve("tickets").resolve(ID));
        var at = FileTime.from(Instant.now().minus(PAST));

        for (var name : List.of(BookPaths.ACCEPT, BookPaths.SEALED)) {
            Files.writeString(ticket.resolve(name), "{}");
            Files.setLastModifiedTime(ticket.resolve(name), at);
        }
        Files.setLastModifiedTime(ticket, at);
    }

    private static GcWorker worker(Path root, ExecutorService executor, List<TicketAlarm> alarms) {
        var tickets = root.resolve("tickets");

        return GcWorker.gcWorker(root,
                                 DiskTickets.diskTickets(HostDirectories.rootedDirectories(tickets), HostAdapters.rootedFiles(tickets), "/"),
                                 executor,
                                 Clock.systemUTC(),
                                 alarms::add);
    }

    /// Hands one collection to a worker of its own and waits until the worker is finished, WITHOUT reading its outcome: the state of a process that died before the poll thread did.
    private static void collectedAndDied(Path root) throws Exception {
        var executor = Executors.newSingleThreadExecutor();

        worker(root, executor, new ArrayList<>()).hand().unwrap();
        executor.shutdown();
        assertThat(executor.awaitTermination(30, TimeUnit.SECONDS)).as("the collection finished").isTrue();
    }

    private static List<String> steps(List<TicketAlarm> alarms) {
        return alarms.stream().map(TicketAlarm::step).toList();
    }

    private static List<TicketAlarm> delivered(Path root) throws Exception {
        var executor = Executors.newSingleThreadExecutor();
        var alarms = new ArrayList<TicketAlarm>();
        var worker = worker(root, executor, alarms);

        worker.hand().unwrap();
        executor.shutdown();
        assertThat(executor.awaitTermination(30, TimeUnit.SECONDS)).as("the collection finished").isTrue();
        worker.collect();
        return alarms;
    }

    @Test
    void aCrashBetweenTheDeleteAndTheDeliveryStillDeliversResultLostOnceAfterTheRestart(@TempDir Path root) throws Exception {
        unstoredSealedTicket(root);
        collectedAndDied(root);
        assertThat(root.resolve("tickets").resolve(ID)).as("the first process deleted the ticket").doesNotExist();

        var afterRestart = delivered(root);

        assertThat(steps(afterRestart)).as("upload-overdue and result-lost, each once, from the records").containsExactly("upload-overdue", "result-lost");
        assertThat(delivered(root)).as("a delivered alarm is not delivered again").isEmpty();
        assertThat(root.resolve("gc-alarms")).as("the delivered records are removed").isEmptyDirectory();
    }

    /// A record directory that cannot be read (a file stands where it must be) stops the collection before any record is due: `pending` fails.
    @Test
    void aRecordThatCannotBeWrittenStopsTheDelete(@TempDir Path root) throws Exception {
        unstoredSealedTicket(root);
        Files.writeString(root.resolve("gc-alarms"), "a file where the record directory must be");

        var alarms = delivered(root);

        assertThat(root.resolve("tickets").resolve(ID)).as("no ticket is deleted before its alarm is durable").exists();
        assertThat(steps(alarms)).as("the failure is the `gc` alarm").containsExactly("gc");
    }

    /// C-V290-R2: the record directory IS listable (so `pending` reads it, no record owed), but no record can be written into it (read-only, 0555). The write failure alone must stop the delete, and
    /// the run reports it as the `gc` alarm whose cause names each record that could not be written. A write failure that is swallowed (reported as success) deletes the ticket.
    @Test
    void aRecordWriteThatFailsInAListableDirectoryStopsTheDeleteAndIsTheGcAlarm(@TempDir Path root) throws Exception {
        assumeTrue(Files.getFileAttributeView(root, PosixFileAttributeView.class) != null, "POSIX permissions");
        unstoredSealedTicket(root);
        var records = Files.createDirectory(root.resolve("gc-alarms"));

        Files.setPosixFilePermissions(records, PosixFilePermissions.fromString("r-xr-xr-x"));
        try {
            assumeFalse(Files.isWritable(records), "a read-only directory is not writable for this user (not root)");

            var alarms = delivered(root);

            assertThat(root.resolve("tickets").resolve(ID)).as("no ticket is deleted when its alarm record cannot be written").exists();
            assertThat(steps(alarms)).as("the write failure is the `gc` alarm, and no alarm is raised from an unwritten record").containsExactly("gc");
            assertThat(alarms.getFirst().cause().message()).as("the `gc` alarm names each record that could not be written")
                                                          .contains("Cannot read " + records.resolve("upload-overdue." + ID))
                                                          .contains("Cannot read " + records.resolve("result-lost." + ID));
        } finally {
            Files.setPosixFilePermissions(records, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
    }
}
