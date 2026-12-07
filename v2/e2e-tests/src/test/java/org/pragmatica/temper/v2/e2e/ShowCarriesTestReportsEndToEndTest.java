package org.pragmatica.temper.v2.e2e;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.cli.adapter.Main;
import org.pragmatica.temper.v2.protocol.record.FailureDetail;
import org.pragmatica.temper.v2.protocol.record.ModuleCount;
import org.pragmatica.temper.v2.protocol.record.Summary;

import static org.assertj.core.api.Assertions.assertThat;

/// C-PARITY (level B): `temper show <id>` through the process entry, the production `ControllerClient` over loopback HTTP, into temperd's ticket route over a real
/// PostgreSQL: the ticket's record carries per-module counts (testcases, failed, skipped) and the failing test's class, method and message, readable without ssh.
class ShowCarriesTestReportsEndToEndTest {
    @TempDir
    Path directory;

    private LiveTemperd temperd;

    @BeforeEach
    void launch() throws Exception {
        temperd = LiveTemperd.launch(directory.resolve("terra"));
    }

    @AfterEach
    void close() throws Exception {
        temperd.close();
    }

    @Test
    void show_aTicketWithOneFailingTest_printsPerModuleCountsAndTheFailuresClassMethodAndMessage() throws Exception {
        var summary = Summary.summary(List.of("p.BTest#breaks"),
                                      "expected 4 but was 5",
                                      List.of(ModuleCount.moduleCount("m-a", "surefire", 3, 0, 1), ModuleCount.moduleCount("m-b", "surefire", 2, 1, 0)),
                                      List.of(FailureDetail.failureDetail("p.BTest", "breaks", "expected 4 but was 5")));

        temperd.insertTicket("e2e200000000", "lane-e2e", summary);

        var answer = Main.run(List.of("show", "e2e200000000"), Map.of("TEMPER_URL", temperd.url(), "TEMPER_KEY", LiveTemperd.KEY)::get);

        assertThat(answer.code()).as(answer.err()).isZero();
        assertThat(answer.out()).contains("m-a", "m-b").contains("p.BTest", "breaks", "expected 4 but was 5");
        assertThat(answer.out().replaceAll("\\s", "")).contains("\"module\":\"m-b\",\"plugin\":\"surefire\",\"testcases\":2,\"failed\":1,\"skipped\":0")
                                                       .contains("\"module\":\"m-a\",\"plugin\":\"surefire\",\"testcases\":3,\"failed\":0,\"skipped\":1");
    }
}
