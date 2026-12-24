package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;
import org.pragmatica.temper.v2.agent.adapter.ArchiveParts;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.verdict.CauseTable;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;

/// temper#596: a job the watcher of `job.sh` ended (exit 10 and `<out>/no-output`) seals `LOST(no-output)` only with `job.sh`'s proof that no test ran (`<out>/no-output-no-test`), `FAILED(no-output)` without it; and its log tail holds every log it has, the list and stacks last.
class NoOutputSealsLostTest {
    private static final TicketId ID = SealFixture.TICKET;
    private static final String EXIT_10 = UnitShowFixture.shown("failed", "failed", "exit-code", "exited", 10);

    private static TicketRecord sealed(Path root, Path state, String shown, Map<String, String> files) throws Exception {
        var host = SealFixture.of(root, shown);
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root(), Option.none());
        var out = wiring.ticket(ID).getParent().getParent().resolve("out").resolve(ID.value());

        Files.createDirectories(out);
        Files.createDirectories(out.getParent().resolveSibling("ws").resolve(ID.value()));
        Files.writeString(out.resolve("own-memory.events"), SealedRealRun.QUIET_COPY);
        for (var file : files.entrySet()) {
            Files.createDirectories(out.resolve(file.getKey()).getParent());
            Files.writeString(out.resolve(file.getKey()), file.getValue());
        }
        wiring.started(ID, host.windows().baseline().unwrap());

        var loop = wiring.loopReplying(ProductionWiringFixture.running(List.of(ID)));

        for (int poll = 0; poll < 4 && !wiring.has(ID, BookPaths.DURABLE); poll++) {
            loop.pollOnce();
        }
        assertThat(wiring.has(ID, BookPaths.DURABLE)).as("record.durable within 4 polls").isTrue();

        return BookStores.MAPPER.readString(Files.readString(wiring.ticket(ID).resolve(BookPaths.SEALED), StandardCharsets.UTF_8), TicketRecord.class).unwrap();
    }

    private static String verdict(TicketRecord record) {
        return VerdictRules.verdict(record).unwrap().text();
    }

    private static String cause(TicketRecord record) {
        return CauseTable.cause(record, VerdictRules.verdict(record).unwrap()).text();
    }

    @Test
    void aHangWithNoTestRunningIsLost(@TempDir Path root, @TempDir Path state) throws Exception {
        var record = sealed(root, state, EXIT_10, Map.of("no-output", "list", "no-output-no-test", ""));

        assertThat(record.exit()).isEqualTo(Exit.Exited.exited(10));
        assertThat(verdict(record)).isEqualTo("LOST(no-output)");
        assertThat(cause(record)).isEqualTo("no-output");
    }

    @Test
    void aHangThatMayBeATestsIsFailed(@TempDir Path root, @TempDir Path state) throws Exception {
        var record = sealed(root, state, EXIT_10, Map.of("no-output", "list"));

        assertThat(verdict(record)).isEqualTo("FAILED(no-output)");
        assertThat(cause(record)).isEqualTo("product");
    }

    @Test
    void aScriptThatHungIsFailedToo(@TempDir Path root, @TempDir Path state) throws Exception {
        assertThat(verdict(sealed(root, state, EXIT_10, Map.of("no-output", "list", "script.log", "")))).isEqualTo("FAILED(no-output)");
    }

    @Test
    void anExit10WithoutTheFileIsTheJobsOwn(@TempDir Path root, @TempDir Path state) throws Exception {
        assertThat(verdict(sealed(root, state, EXIT_10, Map.of("script.log", "")))).isEqualTo("FAILED(rc)");
    }

    @Test
    void aFailedTestOnRecordIsNeverLost(@TempDir Path root, @TempDir Path state) throws Exception {
        var report = "<testsuite name=\"p.T\" tests=\"1\"><testcase name=\"a\" classname=\"p.T\"><failure message=\"m\" type=\"t\">boom</failure></testcase></testsuite>";
        var record = sealed(root, state, EXIT_10, Map.of("no-output", "list", "no-output-no-test", "", "marker", "1\n", "runs/1/reports/target/surefire-reports/TEST-p.T.xml", report));

        assertThat(record.counts().failed()).isEqualTo(1);
        assertThat(verdict(record)).isEqualTo("FAILED(tests)");
    }

    private static String tail(Path root, Map<String, String> files) throws Exception {
        var run = root.resolve("run");

        for (var file : files.entrySet()) {
            Files.createDirectories(run.resolve(file.getKey()).getParent());
            Files.writeString(run.resolve(file.getKey()), file.getValue());
        }
        ArchiveParts.written(root.resolve("ticket"), root.resolve("ws"), run).unwrap();

        return Files.readString(root.resolve("ticket").resolve(UploadPaths.LOG_TAIL));
    }

    /// A bootstrap cut by the deadline leaves no exit file.
    @Test
    void theBootstrapLogIsInTheTailAfterATimeout(@TempDir Path root) throws Exception {
        assertThat(tail(root, Map.of("bootstrap.log", "downloading\n"))).isEqualTo("downloading\n");
    }

    @Test
    void theTailHoldsEveryLogInTheOrderTheyWereWritten(@TempDir Path root) throws Exception {
        assertThat(tail(root, Map.of("no-output", "N", "runs/1/mvn.log", "R", "pom.log", "P", "bootstrap.log", "B", "bootstrap-exit", "0\n"))).isEqualTo("BPRN");
    }

    @Test
    void aFinishedPomStepsLogIsLeftOut(@TempDir Path root) throws Exception {
        assertThat(tail(root, Map.of("runs/1/mvn.log", "R", "pom.log", "P", "pom-exit", "0\n"))).isEqualTo("R");
    }
}
