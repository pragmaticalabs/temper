package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.verdict.CauseTable;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;


/// #438 (C-438-1), #460: the cause `deps-unresolved` end to end. A build exit 6 or 9 whose build log (`runs/1/mvn.log`) names an unresolved artifact (read by `MavenLog`, the one reader; `job.sh` no longer scans) seals with that cause leading and reads `deps-unresolved`;
/// the same exits without it read `product`. Exits and verdicts are as before.
class DepsUnresolvedCauseTest {
    private static final String RESOLUTION_LOG = """
        [INFO] BUILD FAILURE
        [ERROR] Failed to execute goal on project app: Could not resolve dependencies: Could not find artifact org.pragmatica-lite:terra-maven-plugin:jar:1.0.0-rc5 in central
        """;


    private static TicketRecord sealed(Path root, Path state, int rc, String file, String log) throws Exception {
        var host = SealFixture.of(root, UnitShowFixture.shown("failed", "failed", "exit-code", "exited", rc));
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root(), Option.none());
        var out = wiring.ticket(SealFixture.TICKET)
                        .getParent()
                        .getParent()
                        .resolve("out")
                        .resolve(SealFixture.TICKET.value());

        Files.createDirectories(out);
        Files.writeString(out.resolve("maven-reported-failure"), file + "\n");
        Files.createDirectories(out.resolve("runs").resolve("1"));
        Files.writeString(out.resolve("runs").resolve("1").resolve("mvn.log"), log);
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
        var record = sealed(root, state, 6, "Maven exited non-zero; FAILURE modules: app", RESOLUTION_LOG);

        assertThat(record.exit()).isEqualTo(Exit.Exited.exited(6));
        assertThat(read(record)).isEqualTo(TicketCause.DEPS_UNRESOLVED);
    }

    @Test
    void buildExit9WithTheDepsSentenceReadsDepsUnresolved(@TempDir Path root, @TempDir Path state) throws Exception {
        var record = sealed(root, state, 9, "Maven reported BUILD FAILURE with exit 0 (--fail-never or --fail-at-end)", RESOLUTION_LOG);

        assertThat(record.exit()).isEqualTo(Exit.Exited.exited(9));
        assertThat(read(record)).isEqualTo(TicketCause.DEPS_UNRESOLVED);
    }

    @Test
    void buildExit6And9WithoutTheLineReadProduct(@TempDir Path root,
                                                 @TempDir Path state,
                                                 @TempDir Path root2,
                                                 @TempDir Path state2) throws Exception {
        assertThat(read(sealed(root, state, 6, "Maven exited non-zero; FAILURE modules: app", "[INFO] BUILD FAILURE\n"))).isEqualTo(TicketCause.PRODUCT);
        assertThat(read(sealed(root2,
                               state2,
                               9,
                               "Maven reported BUILD FAILURE with exit 0 (--fail-never or --fail-at-end)",
                               "[INFO] BUILD FAILURE\n"))).isEqualTo(TicketCause.PRODUCT);
    }

    /// #538: the line of ticket ulrm8tdklua2's shape (a download cut short) seals as `deps-transfer`, exit and verdict unchanged (`FAILED(rc)`).
    @Test
    void buildExit6WithATruncatedDownloadReadsDepsTransfer(@TempDir Path root, @TempDir Path state) throws Exception {
        var log = """
            [INFO] BUILD FAILURE
            [ERROR] Failed to execute goal on project testing: Could not resolve dependencies: Could not transfer artifact org.testcontainers:testcontainers:jar:1.21.4 from/to central (https://repo.maven.apache.org/maven2): Premature end of Content-Length delimited message body (expected: 10; received: 5)
            """;
        var record = sealed(root, state, 6, "Maven exited non-zero; FAILURE modules: testing", log);

        assertThat(record.exit()).isEqualTo(Exit.Exited.exited(6));
        assertThat(read(record)).isEqualTo(TicketCause.DEPS_TRANSFER);
    }
}
