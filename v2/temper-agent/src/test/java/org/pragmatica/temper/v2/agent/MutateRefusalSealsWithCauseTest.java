package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.mutate.adapter.JobFile;
import org.pragmatica.temper.v2.agent.mutate.adapter.MutateProcess;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.spec.WorkspaceConfinement;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;

/// #406: a mutate unit that ended `REFUSED(preflight-undecided)` (exit 12) left the reason in `<out>/<id>/refused` (`MutateProcess`); the seal carries that line as `TicketRecord.cause`, read by the production findings
/// seam (`ReportFindings`). No file means a cause that says the file is missing (#462), and another exit never reads the file for this. The verdict never reads the cause, so `VERDICT_RULES_VERSION` does not move.
class MutateRefusalSealsWithCauseTest {
    private static final TicketId ID = SealFixture.TICKET;
    private static final String FAILED_RC12 = UnitShowFixture.shown("failed", "failed", "exit-code", "exited", 12);
    private static final String FAILED_RC5 = UnitShowFixture.shown("failed", "failed", "exit-code", "exited", 5);

    private static TicketRecord sealed(Path root, Path state, String shown, String missing) throws Exception {
        var host = SealFixture.of(root, shown);
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root(), Option.none());
        var out = wiring.ticket(ID).getParent().getParent().resolve("out").resolve(ID.value());

        Files.createDirectories(out);
        Files.writeString(out.resolve("own-memory.events"), SealedRealRun.QUIET_COPY);
        if (missing != null) {
            Files.writeString(out.resolve("refused"), missing);
        }
        wiring.started(ID, host.windows().baseline().unwrap());

        var loop = wiring.loopReplying(ProductionWiringFixture.running(List.of(ID)));

        for (int poll = 0; poll < 4 && !wiring.has(ID, BookPaths.DURABLE); poll++) {
            loop.pollOnce();
        }
        assertThat(wiring.has(ID, BookPaths.DURABLE)).as("record.durable within 4 polls").isTrue();

        return BookStores.MAPPER.readString(Files.readString(wiring.ticket(ID).resolve(BookPaths.SEALED), StandardCharsets.UTF_8), TicketRecord.class).unwrap();
    }

    @Test
    void exit12SealsTerminalWithTheReasonTheUnitLeft(@TempDir Path root, @TempDir Path state) throws Exception {
        var record = sealed(root, state, FAILED_RC12, "not definitions: MutantDef.oldText is null\n");

        assertThat(record.exit()).isEqualTo(Exit.Exited.exited(12));
        assertThat(record.cause()).isEqualTo(Option.some("not definitions: MutantDef.oldText is null"));
    }

    @Test
    void exit12WithoutTheFileSaysTheReasonFileIsMissing(@TempDir Path root, @TempDir Path state) throws Exception {
        assertThat(sealed(root, state, FAILED_RC12, null).cause())
            .isEqualTo(Option.some("preflight-undecided: the reason file is missing or empty"));
    }

    @Test
    void anotherExitCarriesNoRefusalCauseEvenWithTheFilePresent(@TempDir Path root, @TempDir Path state) throws Exception {
        assertThat(sealed(root, state, FAILED_RC5, "absent: x\n").cause()).isEqualTo(Option.none());
    }

    /// The reason a real `MutateProcess` leaves in `<out>/refused` for a definitions path, the text the seal then carries: the file is produced by the process, not typed into the test.
    private static String leftBy(Path root, String mutants) throws Exception {
        var out = Files.createDirectories(root.resolve("unit-out"));
        var job = new JobFile(root.resolve("defs-ws").toString(), root.resolve("rows").toString(), root.resolve("no-cgroup").toString(), 1L << 30, 1L << 20, "", List.of("mvn"), mutants, out.resolve("log").toString(), false);
        var file = Files.writeString(root.resolve("job.json"), ProtocolJson.mapper().writeAsString(job).unwrap());

        assertThat(MutateProcess.start(List.of(file.toString()))).isEqualTo(12);

        return Files.readString(out.resolve("refused"), StandardCharsets.UTF_8).trim();
    }

    /// The path is refused with `WorkspaceConfinement.OUTSIDE` (produced by `WorkspaceFiles`: the real parent is not in the real workspace, or the file is itself a link), the process leaves it in `<out>/refused`, and the exit-12 seal carries it as the cause.
    private static void escapeIsNamedInTheSeal(Path root, Path state, String mutants) throws Exception {
        var reason = leftBy(root, mutants);

        assertThat(reason).isEqualTo(WorkspaceConfinement.OUTSIDE.apply(mutants).message());
        assertThat(sealed(root, state, FAILED_RC12, reason + "\n").cause()).isEqualTo(Option.some(reason));
    }

    private static Path workspace(Path root) throws Exception {
        return Files.createDirectories(root.resolve("defs-ws"));
    }

    @Test
    void anAbsoluteDefinitionsPath_isNamedInTheRefusedFileAndTheSeal(@TempDir Path root, @TempDir Path state) throws Exception {
        workspace(root);
        var outside = Files.writeString(root.resolve("outside.json"), "{\"mutants\":[]}");

        escapeIsNamedInTheSeal(root, state, outside.toString());
    }

    @Test
    void aDotDotDefinitionsPath_isNamedInTheRefusedFileAndTheSeal(@TempDir Path root, @TempDir Path state) throws Exception {
        workspace(root);
        Files.writeString(root.resolve("outside.json"), "{\"mutants\":[]}");

        escapeIsNamedInTheSeal(root, state, "../outside.json");
    }

    @Test
    void aSymlinkedDefinitionsFile_isNamedInTheRefusedFileAndTheSeal(@TempDir Path root, @TempDir Path state) throws Exception {
        var outside = Files.writeString(root.resolve("outside.json"), "{\"mutants\":[]}");

        Files.createSymbolicLink(workspace(root).resolve("mutants.json"), outside);

        escapeIsNamedInTheSeal(root, state, "mutants.json");
    }

    @Test
    void aSymlinkedParentDirectory_isNamedInTheRefusedFileAndTheSeal(@TempDir Path root, @TempDir Path state) throws Exception {
        var outside = Files.createDirectories(root.resolve("outside-dir"));

        Files.writeString(outside.resolve("mutants.json"), "{\"mutants\":[]}");
        Files.createSymbolicLink(workspace(root).resolve("defs"), outside);

        escapeIsNamedInTheSeal(root, state, "defs/mutants.json");
    }
}
