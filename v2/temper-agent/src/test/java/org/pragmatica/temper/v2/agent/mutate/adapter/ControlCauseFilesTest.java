package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.ReportFindings;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;

/// #457: the quote of a red control comes from the build log (`HostText`, `FileBuildLog`), and the leg travels from the driver to the sealed record through `<out>/<id>/control-red`
/// (`DiskRowSink.sealControlCause`, read by `ReportFindings.cause` for rc 16).
class ControlCauseFilesTest {
    private static final String LOG = String.join("\n",
                                                  "[INFO] Scanning for projects...",
                                                  "[ERROR]",
                                                  "[ERROR] Failed to execute goal on project m: Could not resolve dependencies for project m",
                                                  "[ERROR] COMPILATION ERROR :",
                                                  "[ERROR] /w/src/A.java:[3,9] cannot find symbol",
                                                  "[ERROR] /w/src/B.java:[4,1] other");

    @TempDir
    Path out;

    @Test
    void theCompilersFirstErrorIsTheFirstLineNamingAJavaFileAndPosition() {
        assertThat(HostText.firstCompilerError(LOG)).isEqualTo(Option.some("[ERROR] /w/src/A.java:[3,9] cannot find symbol"));
        assertThat(HostText.firstCompilerError("[ERROR] Could not resolve dependencies")).isEqualTo(Option.none());
    }

    @Test
    void theFirstMavenErrorSkipsTheBareSeparatorLine() {
        assertThat(HostText.firstMavenError(LOG)).isEqualTo(Option.some("[ERROR] Failed to execute goal on project m: Could not resolve dependencies for project m"));
        assertThat(HostText.firstMavenError("[INFO] fine\n[ERROR]\n")).isEqualTo(Option.none());
    }

    @Test
    void aQuoteIsOneLineCutAtTheLimit() {
        var quote = HostText.firstMavenError("[ERROR] " + "x".repeat(2000)).unwrap();

        assertThat(quote).hasSize(HostText.ERROR_LIMIT).doesNotContain("\n");
    }

    @Test
    void theFileLogGivesBothErrors() throws Exception {
        var log = Files.writeString(out.resolve("mutate.log"), LOG);
        var errors = FileBuildLog.fileBuildLog(log).errors();

        assertThat(errors.compile()).isEqualTo(Option.some("[ERROR] /w/src/A.java:[3,9] cannot find symbol"));
        assertThat(errors.first().unwrap()).startsWith("[ERROR] Failed to execute goal");
    }

    @Test
    void anUnreadableLogDegradesToNoQuote() {
        var errors = FileBuildLog.fileBuildLog(out.resolve("absent.log")).errors();

        assertThat(errors.compile()).isEqualTo(Option.none());
        assertThat(errors.first()).isEqualTo(Option.none());
    }

    @Test
    void theSealedLegIsReadAsTheCauseOfExit16() {
        var sink = DiskRowSink.diskRowSink(out.resolve("aaaaaaaaaaa1/rows"));

        assertThat(sink.sealControlCause("control-compile; [ERROR] A.java:[1,1] boom").isSuccess()).isTrue();
        assertThat(cause("aaaaaaaaaaa1", 16)).isEqualTo(Option.some("control-compile; [ERROR] A.java:[1,1] boom"));
        assertThat(cause("aaaaaaaaaaa1", 15)).as("only the control-red exit reads it").isEqualTo(Option.none());
    }

    @Test
    void aControlRedExitWithNoLegFileHasNoCause() {
        assertThat(cause("aaaaaaaaaaa2", 16)).isEqualTo(Option.none());
    }

    private Option<String> cause(String ticket, int rc) {
        return ReportFindings.reportFindings(out.resolve("ws"), out, _ -> {})
                             .cause(TicketId.ticketId(ticket).unwrap(), Exit.Exited.exited(rc));
    }
}
