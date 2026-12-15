package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.AgentSeams;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.NetMode;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;

/// C-ARCHIVE-PRODUCER (level B): `log-tail.txt` and `reports.xml` had readers (`DiskArchiveStore`) and no writer, so the archive of a real run was empty.
/// A run as the unit leaves it (`<out>/<id>/runs/1/mvn.log`, a surefire and a failsafe report in the workspace, a report older than the launch marker) goes through the
/// PRODUCTION seal (`AgentSeams.production().findings()`, the production `DiskArchiveStore`); the archive the seal kept (the bytes the upload sends and the record's `archive.sha256` names)
/// holds the build log's last `ArchiveTars.LOG_LIMIT` bytes and every report of the run, and the record names the log's cut. The controller's archive store takes exactly this tar
/// (`TestArchive` in temperd pins its reader against the same member names); `GET /tickets/{id}/log` is #261's [guess: it reads the `log` member this test pins].
class ArchiveIsProducedAtSealTest {
    private static final int LOG_BOUND = 2 << 20;
    private static final String FIRST_LINE = "FIRST LINE OF THE BUILD LOG\n";
    private static final String LAST_LINE = "BUILD FAILURE: expected 4 but was 5\n";

    private static Spec mutate() {
        return Spec.spec("pragmaticalabs/temper", StartPathFixture.HEAD, JobKind.MUTATE, List.of("compile"), List.of(), List.of(), Option.none(), 1, false, List.of("m1"), false, NetMode.HOST, Option.some(3600)).unwrap();
    }

    private static byte[] buildLog() {
        var bytes = new byte[LOG_BOUND + 4096];

        Arrays.fill(bytes, (byte) '.');
        System.arraycopy(FIRST_LINE.getBytes(StandardCharsets.UTF_8), 0, bytes, 0, FIRST_LINE.length());
        System.arraycopy(LAST_LINE.getBytes(StandardCharsets.UTF_8), 0, bytes, bytes.length - LAST_LINE.length(), LAST_LINE.length());
        return bytes;
    }

    private static String text(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }

    @Test
    @SuppressWarnings("unchecked")
    void aRunsSealedArchiveHoldsTheBuildLogsLastBytesAndEveryReportOfTheRun(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws IOException {
        var host = SealFixture.of(root, UnitShowFixture.ended("success", "exited", 0));
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root(), AgentSeams.production().findings());
        var sent = new ArrayList<PollBody>();

        wiring.started(StartPathFixture.ID, host.windows().baseline().unwrap());
        Files.writeString(wiring.ticket(StartPathFixture.ID).resolve(BookPaths.ACCEPT),
                          BookStores.acceptText(AcceptRecord.acceptRecord(StartPathFixture.ID, 7, ProductionWiringFixture.B).withSpec(mutate())).unwrap());
        var out = wiring.state().resolve("out").resolve(StartPathFixture.ID.value());
        var stale = wiring.state().resolve("ws").resolve(StartPathFixture.ID.value());

        ReportFixture.report(stale, "m-old", "surefire", "OldTest", 1, ReportFixture.ok("p.OldTest", "committedLongAgo"));
        Files.setLastModifiedTime(stale.resolve("m-old/target/surefire-reports/TEST-OldTest.xml"), java.nio.file.attribute.FileTime.from(Instant.now().minus(Duration.ofDays(2))));
        ReportFixture.text(out.resolve("runs").resolve("1").resolve("exit"), "0\n");
        ReportFixture.text(out.resolve("marker"), Instant.now().minus(Duration.ofMinutes(1)).getEpochSecond() + "000000000\n");
        Files.write(out.resolve("runs").resolve("1").resolve("mvn.log"), buildLog());
        var workspace = wiring.state().resolve("ws").resolve(StartPathFixture.ID.value());

        ReportFixture.report(workspace, "m-a", "surefire", "ATest", 2, ReportFixture.ok("p.ATest", "one"), ReportFixture.ok("p.ATest", "two"));
        ReportFixture.report(workspace, "m-b", "failsafe", "BIT", 1, ReportFixture.failure("p.BIT", "breaks", "expected 4 but was 5"));
        var loop = wiring.loopSending(WiredFixture.quiet(hostRoot), sent, ProductionWiringFixture.running(List.of(StartPathFixture.ID)), ProductionWiringFixture.running(List.of(StartPathFixture.ID)));

        var ticket = wiring.ticket(StartPathFixture.ID);

        Files.write(ticket.resolve("archive-attempts"), new byte[]{1});
        loop.pollOnce().unwrap();
        var archive = Files.readAllBytes(ticket.resolve(UploadPaths.ARCHIVE));
        var members = ArchiveSealTest.Tar.members(archive);
        var log = text(members.get("log"));
        var reports = text(members.get("reports.xml"));
        var record = (Map<String, Object>) BookStores.MAPPER.readString(Files.readString(ticket.resolve(BookPaths.SEALED)), Map.class).unwrap();
        var cuts = String.valueOf(((Map<String, Object>) record.get("archive")).get("cuts"));

        assertThat(log).as("log member: the build log's last bytes, cut at the bound").hasSize(LOG_BOUND).endsWith(LAST_LINE).doesNotContain("FIRST LINE");
        assertThat(cuts).as("the record names the log's cut").contains("log").contains("4096");
        assertThat(reports).as("reports.xml: every surefire and failsafe report of the run").contains("p.ATest", "one", "two").contains("p.BIT", "breaks", "expected 4 but was 5");
        assertThat(reports).as("a report older than the launch marker is not this run's").doesNotContain("committedLongAgo");
        assertThat(Files.readString(ticket.resolve(UploadPaths.LOG_TAIL))).as("the part the readers delete at ack and GC").isNotEmpty();
        assertThat(ticket.resolve("archive-attempts")).as("the production wiring clears the count of a ticket whose archive was made (C-378): the guard is in the seal's path").doesNotExist();
    }
}
