package org.pragmatica.temper.v2.agent;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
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

/// #471: the collector's reach over `jobs/<id>`, the job's own directory (its temp dir `tmp`), through the production `GcWorker` on a real state directory. A job directory no ticket owns (a crash after it was made, before
/// its ticket or workspace) is collected once it is older than the keep time, as an orphan workspace is; the job directory of a ticket that still exists and is not yet due (a running job: accepted, not acknowledged) is KEPT,
/// whatever the directory's own age says; a file under `jobs/` is no job directory and is left; and a symlink under `jobs/` is never followed: once its OWN mtime is past the keep time it is unlinked as an entry (what it names is
/// untouched), and before that it is left, so nothing outside `jobs/` can be reached through it (v476a F1).
class GcWorkerJobDirsTest {
    private static final String ORPHAN = "t10000000001";
    private static final String RUNNING = "t10000000002";
    private static final Instant LONG_AGO = Instant.now().minusSeconds(30L * 24 * 3600);

    private static Path jobDir(Path root, String id, Instant modified) throws Exception {
        var tmp = Files.createDirectories(root.resolve("jobs").resolve(id).resolve("tmp"));

        Files.writeString(tmp.resolve("scratch"), "x");
        Files.setLastModifiedTime(root.resolve("jobs").resolve(id), FileTime.from(modified));
        return root.resolve("jobs").resolve(id);
    }

    /// A ticket that was accepted and is running: `accept.json` only, born now, so it is well inside its life.
    private static void runningTicket(Path root, String id) throws Exception {
        var ticket = Files.createDirectories(root.resolve("tickets").resolve(id));

        Files.writeString(ticket.resolve(BookPaths.ACCEPT), "{}");
    }

    private static List<TicketAlarm> collected(Path root) throws Exception {
        var tickets = Files.createDirectories(root.resolve("tickets"));
        var executor = Executors.newSingleThreadExecutor();
        var alarms = new ArrayList<TicketAlarm>();
        var worker = GcWorker.gcWorker(root,
                                       DiskTickets.diskTickets(HostDirectories.rootedDirectories(tickets), HostAdapters.rootedFiles(tickets), "/"),
                                       executor,
                                       Clock.systemUTC(),
                                       alarms::add);

        worker.hand().unwrap();
        executor.shutdown();
        assertThat(executor.awaitTermination(30, TimeUnit.SECONDS)).as("the collection finished").isTrue();
        worker.collect();
        return alarms;
    }

    @Test
    void aJobDirectoryWithNoTicketInTheBookIsCollectedOnceOlderThanTheKeepTime(@TempDir Path root) throws Exception {
        var orphan = jobDir(root, ORPHAN, LONG_AGO);

        assertThat(collected(root)).as("no alarm").isEmpty();
        assertThat(orphan).as("the orphan job directory and its temp dir").doesNotExist();
    }

    @Test
    void aYoungOrphanJobDirectoryIsKeptUntilTheKeepTimeHasPassed(@TempDir Path root) throws Exception {
        var young = jobDir(root, ORPHAN, Instant.now());

        collected(root);

        assertThat(young.resolve("tmp/scratch")).exists();
    }

    /// temper#582: a kept checkout holds about 35 MB of kernel memory (its inodes), so a workspace goes half an hour after its ticket is done.
    @Test
    void aWorkspaceIsKeptForHalfAnHour_andThenCollected(@TempDir Path root) throws Exception {
        var old = Files.createDirectories(root.resolve("ws").resolve(ORPHAN));
        var young = Files.createDirectories(root.resolve("ws").resolve(RUNNING));

        Files.setLastModifiedTime(old, FileTime.from(Instant.now().minusSeconds(31 * 60)));
        Files.setLastModifiedTime(young, FileTime.from(Instant.now().minusSeconds(28 * 60)));

        assertThat(collected(root)).as("no alarm").isEmpty();
        assertThat(old).as("31 minutes old").doesNotExist();
        assertThat(young).as("28 minutes old").exists();
    }

    @Test
    void theJobDirectoryOfARunningTicketIsKeptWhateverItsOwnAge(@TempDir Path root) throws Exception {
        runningTicket(root, RUNNING);
        var running = jobDir(root, RUNNING, LONG_AGO);
        var orphan = jobDir(root, ORPHAN, LONG_AGO);

        collected(root);

        assertThat(running.resolve("tmp/scratch")).as("the running job's temp dir").exists();
        assertThat(orphan).as("control: the orphan beside it is collected").doesNotExist();
    }

    @Test
    void aYoungSymlinkAndAFileUnderJobsAreLeft_andTheLinkIsNotFollowed(@TempDir Path root, @TempDir Path outside) throws Exception {
        var target = Files.createDirectories(outside.resolve("precious"));

        Files.writeString(target.resolve("data"), "keep");
        Files.setLastModifiedTime(target, FileTime.from(LONG_AGO));
        Files.createDirectories(root.resolve("jobs"));
        var link = Files.createSymbolicLink(root.resolve("jobs").resolve(ORPHAN), target);
        var file = Files.writeString(root.resolve("jobs").resolve(RUNNING), "not a directory");

        assertThat(collected(root)).as("no alarm: nothing failed").isEmpty();
        assertThat(target.resolve("data")).as("what the link names is never reached").exists();
        assertThat(Files.exists(link, LinkOption.NOFOLLOW_LINKS)).as("a link younger than the keep time is left").isTrue();
        assertThat(file).as("a file is no job directory").exists();
    }

    @Test
    void anAgedSymlinkUnderJobsIsUnlinked_andWhatItNamesIsIntact(@TempDir Path root, @TempDir Path outside) throws Exception {
        var target = Files.createDirectories(outside.resolve("precious"));

        Files.writeString(target.resolve("data"), "keep");
        Files.createDirectories(root.resolve("jobs"));
        var link = Files.createSymbolicLink(root.resolve("jobs").resolve(ORPHAN), target);

        Files.getFileAttributeView(link, BasicFileAttributeView.class, LinkOption.NOFOLLOW_LINKS)
             .setTimes(FileTime.from(LONG_AGO), null, null);

        assertThat(collected(root)).as("no alarm: nothing failed").isEmpty();
        assertThat(Files.exists(link, LinkOption.NOFOLLOW_LINKS)).as("the aged link itself is unlinked").isFalse();
        assertThat(target.resolve("data")).as("what the link names is never reached").hasContent("keep");
        assertThat(target).as("the link's target directory is not removed").isDirectory();
    }
}
