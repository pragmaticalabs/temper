package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.AgentSeams;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.NetMode;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.verdict.CauseTable;
import org.pragmatica.temper.v2.protocol.verdict.FailureKind;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;

/// #550: the seal of a `script` ticket over the production wiring. `<out>/<id>/script.log` exists exactly when `job.sh` started the script (`JobShScriptTest`): with it the exit code is the script's own, so no number is
/// read as one of job.sh's failures and the record names no cause; without it the exit is job.sh's and is named as for every other kind. The script's log is the archive's log. A script the kernel or the deadline
/// killed is read from the unit alone, as for every other kind.
class ScriptExitIsItsOwnTest {
    private static final TicketId ID = SealFixture.TICKET;
    private static final String LOG = "[ERROR] BUILD FAILURE\nthe script said so\n";

    @TempDir
    Path root;

    @TempDir
    Path state;

    private ProductionWiringFixture wiring;

    private static Spec script() {
        return Spec.spec("pragmaticalabs/temper", StartPathFixture.HEAD, JobKind.SCRIPT, List.of("ci/run.sh", "one"), List.of(), List.of(), Option.some(2), 1, false, List.of(), false, NetMode.HOST, Option.some(3600), Option.none())
                   .unwrap();
    }

    private TicketRecord sealed(String shown, Map<String, String> left) throws IOException {
        return sealed(shown, left, SealedRealRun.QUIET_COPY);
    }

    /// Seals a script ticket whose unit ended as `shown` and left the files `left` and the copy `events` of its own memory counters in `<out>/<id>`.
    private TicketRecord sealed(String shown, Map<String, String> left, String events) throws IOException {
        var host = SealFixture.of(root, shown);

        wiring = new ProductionWiringFixture(state, host.runner(), host.root(), AgentSeams.production().findings());
        wiring.started(ID, host.windows().baseline().unwrap());
        Files.writeString(wiring.ticket(ID).resolve(BookPaths.ACCEPT), BookStores.acceptText(AcceptRecord.acceptRecord(ID, 7, ProductionWiringFixture.B).withSpec(script())).unwrap());

        var out = wiring.state().resolve("out").resolve(ID.value());

        Files.createDirectories(out.resolve("runs"));
        ReportFixture.text(out.resolve("marker"), Instant.now().minus(Duration.ofMinutes(1)).getEpochSecond() + "000000000\n");
        ReportFixture.text(out.resolve(UnitArgv.OWN_EVENTS), events);
        for (var file : left.entrySet()) {
            ReportFixture.text(out.resolve(file.getKey()), file.getValue());
        }
        host.ownGone();

        var loop = wiring.loopReplying(ProductionWiringFixture.running(List.of(ID)));

        for (int poll = 0; poll < 4 && !wiring.has(ID, BookPaths.DURABLE); poll++) {
            loop.pollOnce();
        }
        assertThat(wiring.has(ID, BookPaths.DURABLE)).as("record.durable within 4 polls").isTrue();

        return BookStores.MAPPER.readString(Files.readString(wiring.ticket(ID).resolve(BookPaths.SEALED), StandardCharsets.UTF_8), TicketRecord.class).unwrap();
    }

    private static String failed(int rc) {
        return UnitShowFixture.shown("failed", "failed", "exit-code", "exited", rc);
    }

    private static Verdict verdict(TicketRecord record) {
        return VerdictRules.verdict(record).unwrap();
    }

    @ParameterizedTest(name = "exit {0}")
    @ValueSource(ints = {1, 2, 3, 4, 6, 7, 8, 9, 12, 16, 137, 143})
    void aStartedScriptsExitIsItsOwnAndNamesNoCause(int rc) throws IOException {
        var record = sealed(failed(rc), Map.of("script.log", LOG));

        assertThat(record.exit()).isEqualTo(Exit.Exited.exited(rc));
        assertThat(record.cause()).as("no cause is made from the number").isEqualTo(Option.none());
        assertThat(verdict(record)).isEqualTo(Verdict.Failed.failed(FailureKind.RC));
        assertThat(CauseTable.cause(record, verdict(record))).isEqualTo(TicketCause.PRODUCT);
    }

    /// Design 10: the file decides, not the number, also when a name job.sh uses for its own failure is there.
    @ParameterizedTest(name = "exit {0}")
    @ValueSource(ints = {3, 12})
    void aFileNamedAsARefusalDoesNotNameAStartedScriptsExit(int rc) throws IOException {
        assertThat(sealed(failed(rc), Map.of("script.log", LOG, "refused", "repo-local-in-config\n")).cause()).isEqualTo(Option.none());
    }

    @Test
    void aStartedScriptThatPrintedNothingStillOwnsItsExit() throws IOException {
        assertThat(sealed(failed(7), Map.of("script.log", "")).cause()).isEqualTo(Option.none());
    }

    @Test
    void aScriptThatExitedZeroPasses() throws IOException {
        assertThat(verdict(sealed(UnitShowFixture.ended("success", "exited", 0), Map.of("script.log", LOG)))).isEqualTo(Verdict.Passed.passed());
    }

    @Test
    void anExitBeforeTheScriptStartedIsJobShs() throws IOException {
        assertThat(sealed(failed(7), Map.of("toolchain-missing", "mvn\n")).cause()).isEqualTo(Option.some("toolchain-missing: mvn"));
    }

    @Test
    void aRefusalBeforeTheScriptStartedIsJobShs() throws IOException {
        assertThat(sealed(failed(3), Map.of("refused", "repo-local-in-config\n")).cause()).isEqualTo(Option.some("repo-local-in-config"));
    }

    /// The controller never re-books the result of a script that started, so a job that ended before the start must say so: these exits leave no file that names them.
    @ParameterizedTest(name = "exit {0}")
    @ValueSource(ints = {2, 4})
    void anExitBeforeTheScriptStartedThatNothingNamesSaysTheScriptNeverStarted(int rc) throws IOException {
        assertThat(sealed(failed(rc), Map.of()).cause()).isEqualTo(Option.some("script-not-started"));
    }

    @Test
    void theScriptsLogIsTheArchivesLog() throws IOException {
        sealed(failed(1), Map.of("script.log", LOG));

        var archive = Files.readAllBytes(wiring.ticket(ID).resolve(UploadPaths.ARCHIVE));

        assertThat(new String(ArchiveSealTest.Tar.members(archive).get("log"), StandardCharsets.UTF_8)).isEqualTo(LOG);
    }

    @Test
    void aScriptKilledAtTheDeadlineIsATimeout() throws IOException {
        var record = sealed(UnitShowFixture.shown("failed", "failed", "timeout", "killed", 15), Map.of("script.log", LOG));

        assertThat(verdict(record)).isEqualTo(Verdict.Failed.failed(FailureKind.TIMEOUT));
    }

    @Test
    void aScriptOverItsMemoryLimitIsAnOom() throws IOException {
        var record = sealed(UnitShowFixture.shown("failed", "failed", "oom-kill", "killed", 9), Map.of("script.log", LOG), "low 0\nhigh 0\nmax 4\noom 1\noom_kill 1\noom_group_kill 0\n");

        assertThat(verdict(record)).isEqualTo(Verdict.Failed.failed(FailureKind.OOM));
    }
}
