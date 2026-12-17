package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.adapter.ReportFindings;
import org.pragmatica.temper.v2.agent.adapter.UnresolvedArtifact;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.verdict.CauseTable;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;


/// #438 (C-438-1): the cause `deps-unresolved` end to end. A build exit 6 or 9 whose `maven-reported-failure` leads with it (what `job.sh` writes on "Could not find artifact") seals with that cause and reads `deps-unresolved`;
/// the same exits without it read `product`. A mutate control (exit 16) has no such file: `ReportFindings` scans `mutate.log` with the same sentence. Exits and verdicts are as before.
class DepsUnresolvedCauseTest {
    private static final String SENTENCE = "deps-unresolved; org.pragmatica-lite:terra-maven-plugin:jar:1.0.0-rc5; " + UnresolvedArtifact.SERVED;

    private static final String MUTATE_LOG = """
        [INFO] Reactor Summary for temper v2:
        [INFO] temper v2 controller daemon (S3 Terra app) ......... FAILURE [  0.510 s]
        [INFO] BUILD FAILURE
        [ERROR] Plugin org.pragmatica-lite:terra-maven-plugin:1.0.0-rc5 or one of its dependencies could not be resolved:
        [ERROR] Could not find artifact org.pragmatica-lite:terra-maven-plugin:jar:1.0.0-rc5 in central
        """;

    private static TicketRecord sealed(Path root, Path state, int rc, String file) throws Exception {
        var host = SealFixture.of(root, UnitShowFixture.shown("failed", "failed", "exit-code", "exited", rc));
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root(), Option.none());
        var out = wiring.ticket(SealFixture.TICKET)
                        .getParent()
                        .getParent()
                        .resolve("out")
                        .resolve(SealFixture.TICKET.value());

        Files.createDirectories(out);
        Files.writeString(out.resolve("maven-reported-failure"), file + "\n");
        Files.writeString(out.resolve("own-memory.events"), SealedRealRun.QUIET_COPY);
        wiring.started(SealFixture.TICKET,
                       host.windows().baseline().unwrap());
        var loop = wiring.loopReplying(ProductionWiringFixture.running(List.of(SealFixture.TICKET)));

        for (int poll = 0; poll < 4 && !wiring.has(SealFixture.TICKET, BookPaths.DURABLE); poll++) {
            loop.pollOnce();
        }

        assertThat(wiring.has(SealFixture.TICKET, BookPaths.DURABLE)).as("record.durable within 4 polls").isTrue();

        return BookStores.MAPPER.readString(Files.readString(wiring.ticket(SealFixture.TICKET).resolve(BookPaths.SEALED),
                                                             StandardCharsets.UTF_8),
                                            TicketRecord.class)
                                .unwrap();
    }

    private static TicketCause read(TicketRecord record) {
        return CauseTable.cause(record,
                                VerdictRules.verdict(record).unwrap());
    }

    @Test
    void buildExit6WithTheDepsSentenceReadsDepsUnresolved(@TempDir Path root, @TempDir Path state) throws Exception {
        var record = sealed(root, state, 6, SENTENCE + "; Maven exited non-zero; FAILURE modules: app");

        assertThat(record.exit()).isEqualTo(Exit.Exited.exited(6));
        assertThat(read(record)).isEqualTo(TicketCause.DEPS_UNRESOLVED);
    }

    @Test
    void buildExit9WithTheDepsSentenceReadsDepsUnresolved(@TempDir Path root, @TempDir Path state) throws Exception {
        var record = sealed(root, state, 9, SENTENCE);

        assertThat(record.exit()).isEqualTo(Exit.Exited.exited(9));
        assertThat(read(record)).isEqualTo(TicketCause.DEPS_UNRESOLVED);
    }

    @Test
    void buildExit6And9WithoutTheLineReadProduct(@TempDir Path root,
                                                 @TempDir Path state,
                                                 @TempDir Path root2,
                                                 @TempDir Path state2) throws Exception {
        assertThat(read(sealed(root, state, 6, "Maven exited non-zero; FAILURE modules: app"))).isEqualTo(TicketCause.PRODUCT);
        assertThat(read(sealed(root2,
                               state2,
                               9,
                               "Maven reported BUILD FAILURE with exit 0 (--fail-never or --fail-at-end)"))).isEqualTo(TicketCause.PRODUCT);
    }

    private static Option<String> mutateCause(Path out, String log) throws Exception {
        var dir = Files.createDirectories(out.resolve(SealFixture.TICKET.value()));

        if (log != null) {
            Files.writeString(dir.resolve("mutate.log"), log);
        }

        return ReportFindings.reportFindings(out.resolve("ws"),
                                             out,
                                             _ -> {})
                             .cause(SealFixture.TICKET,
                                    Exit.Exited.exited(16));
    }

    @Test
    void mutateExit16WithAResolutionFailureInMutateLogGetsTheSentence(@TempDir Path out) throws Exception {
        assertThat(mutateCause(out, MUTATE_LOG)).isEqualTo(Option.some(SENTENCE));
    }

    @Test
    void mutateExit16WithoutOneOrWithoutALogHasNoCause(@TempDir Path out, @TempDir Path out2) throws Exception {
        assertThat(mutateCause(out, "[INFO] Reactor Summary\n[ERROR] Tests run: 1, Failures: 1\n")).isEqualTo(Option.none());
        assertThat(mutateCause(out2, null)).isEqualTo(Option.none());
    }

    @Test
    void mutateExit16IgnoresAResolutionLineBeforeTheOuterSummary(@TempDir Path out) throws Exception {
        assertThat(mutateCause(out,
                               "[ERROR] Could not find artifact nested:x:jar:1 in central\n[INFO] Reactor Summary\n[INFO] BUILD FAILURE\n")).isEqualTo(Option.none());
    }
}
