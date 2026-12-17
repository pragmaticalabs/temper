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
import org.pragmatica.temper.v2.agent.adapter.ArchiveTars;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.adapter.RecordDigest;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.NetMode;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;

/// #437: a MUTATE unit execs its driver before the runs loop, so `<out>/<id>/runs/` is empty and the control's and the mutants' maven output is only in `<out>/<id>/mutate.log`.
/// The seal of such a unit (production wiring, as `ArchiveIsProducedAtSealTest`) must ship that file: the archive's `log` member holds it, and the archive is not the empty archive
/// (`ArchiveTars.archive` of an empty log and empty reports: the 2560-byte tar every mutate record carried). Dropping the copy of `mutate.log` turns this red.
class MutateArchiveHoldsTheMavenLogTest {
    private static final String CONTROL = "[INFO] control: BUILD FAILURE, CalcTest expected 4 but was 5\n";
    private static final String MUTANT = "[INFO] m1: Tests run: 3, Failures: 1\n";

    private static Spec mutate() {
        return Spec.spec("pragmaticalabs/temper", StartPathFixture.HEAD, JobKind.MUTATE, List.of("compile"), List.of(), List.of(), Option.none(), 1, false, List.of("m1"), false, NetMode.HOST, Option.some(3600)).unwrap();
    }

    private static String text(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static final int LOG_BOUND = 2 << 20;

    /// The sealed archive's tar of a mutate ticket whose `<out>/mutate.log` holds `log`, and the ticket's directory.
    private record Sealed(byte[] archive, Path ticket) {}

    private static Sealed sealed(Path root, Path state, Path hostRoot, byte[] log) throws IOException {
        var host = SealFixture.of(root, UnitShowFixture.ended("success", "exited", 0));
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root(), AgentSeams.production().findings());
        var sent = new ArrayList<PollBody>();

        wiring.started(StartPathFixture.ID, host.windows().baseline().unwrap());
        Files.writeString(wiring.ticket(StartPathFixture.ID).resolve(BookPaths.ACCEPT),
                          BookStores.acceptText(AcceptRecord.acceptRecord(StartPathFixture.ID, 7, ProductionWiringFixture.B).withSpec(mutate())).unwrap());
        var out = wiring.state().resolve("out").resolve(StartPathFixture.ID.value());

        Files.createDirectories(out.resolve("runs"));
        ReportFixture.text(out.resolve("marker"), Instant.now().minus(Duration.ofMinutes(1)).getEpochSecond() + "000000000\n");
        Files.write(out.resolve("mutate.log"), log);
        var loop = wiring.loopSending(WiredFixture.quiet(hostRoot), sent, ProductionWiringFixture.running(List.of(StartPathFixture.ID)), ProductionWiringFixture.running(List.of(StartPathFixture.ID)));
        var ticket = wiring.ticket(StartPathFixture.ID);

        loop.pollOnce().unwrap();
        return new Sealed(Files.readAllBytes(ticket.resolve(UploadPaths.ARCHIVE)), ticket);
    }

    @Test
    void aMutateTicketsSealedArchiveHoldsMutateLogAndIsNotTheEmptyArchive(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws IOException {
        var sealed = sealed(root, state, hostRoot, (CONTROL + MUTANT).getBytes(StandardCharsets.UTF_8));
        var members = ArchiveSealTest.Tar.members(sealed.archive());
        var empty = ArchiveTars.archive(new byte[0], 0, new byte[0]).unwrap().tar();

        assertThat(text(members.get("log"))).as("log member of a mutate ticket whose control ran: the control's and the mutant's maven output").isEqualTo(CONTROL + MUTANT);
        assertThat(Files.readString(sealed.ticket().resolve(UploadPaths.LOG_TAIL))).as("the log part the readers read").isEqualTo(CONTROL + MUTANT);
        assertThat(RecordDigest.sha256(sealed.archive()).unwrap()).as("the archive is not the empty archive").isNotEqualTo(RecordDigest.sha256(empty).unwrap());
    }

    /// The case #437 exists for: a control-red run whose maven output is longer than the log bound. `ArchiveTars.LOG_LIMIT` keeps the TAIL, and a red control ends its output with the
    /// `[ERROR]` block and `BUILD FAILURE` (no mutant runs after it), so those lines must be in the `log` member (what `temper log` shows) while the head of the output is cut and named.
    @Test
    void aControlRedLogLongerThanTheBoundKeepsItsErrorLines(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws IOException {
        var failure = "[INFO] BUILD FAILURE\n[ERROR] Failed to execute goal surefire: There are test failures. CalcTest expected 4 but was 5\n";
        var bytes = new byte[LOG_BOUND + 4096];

        Arrays.fill(bytes, (byte) '.');
        System.arraycopy("FIRST LINE OF THE CONTROL\n".getBytes(StandardCharsets.UTF_8), 0, bytes, 0, 26);
        System.arraycopy(failure.getBytes(StandardCharsets.UTF_8), 0, bytes, bytes.length - failure.length(), failure.length());
        var sealed = sealed(root, state, hostRoot, bytes);
        var log = text(ArchiveSealTest.Tar.members(sealed.archive()).get("log"));

        assertThat(log).as("the log member: the control's last bytes, cut at the bound").hasSize(LOG_BOUND).endsWith(failure).doesNotContain("FIRST LINE");
    }
}
