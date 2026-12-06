package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.ReportCounter;

import static org.pragmatica.temper.v2.agent.ReportFixture.EVERY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;
import static org.pragmatica.temper.v2.agent.ReportFixture.ok;
import static org.pragmatica.temper.v2.agent.ReportFixture.report;
import static org.pragmatica.temper.v2.agent.ReportFixture.text;

/// The C-S2-HOSTREAD rule applied to reports: a report that cannot be read, or is not well-formed, is a failure, never zero
/// testcases. A DOCTYPE is refused outright (no entity is ever resolved).
class ReportUnreadableIsNotZeroTest {
    private static String message(Path root) {
        return ReportCounter.tally(root, EVERY).fold(cause -> cause.message(), _ -> "counted");
    }

    @Test
    void aTruncatedReportIsAFailureNamingIt(@TempDir Path workspace) {
        report(workspace, "m", "surefire", "Good", 1, ok("p.G", "a()"));
        text(workspace.resolve("m/target/surefire-reports/TEST-Cut.xml"), "<testsuite tests=\"2\"><testcase name=\"a()\" classname=\"p.C\"/>");
        assertThat(message(workspace)).contains("TEST-Cut.xml").doesNotContain("counted");
    }

    @Test
    void aDoctypeIsRefusedAndTheEntityIsNeverRead(@TempDir Path workspace) throws IOException {
        var secret = Files.writeString(workspace.resolve("secret.txt"), "TOP-SECRET-VALUE");

        text(workspace.resolve("m/target/surefire-reports/TEST-Xxe.xml"),
             "<?xml version=\"1.0\"?><!DOCTYPE s [<!ENTITY x SYSTEM \"" + secret.toUri() + "\">]><testsuite tests=\"1\">"
             + "<testcase name=\"&x;\" classname=\"p.X\"/></testsuite>");
        assertThat(message(workspace)).contains("TEST-Xxe.xml").doesNotContain("counted").doesNotContain("TOP-SECRET-VALUE");
    }

    @Test
    void aDirectoryWhereAReportShouldBeIsAFailure(@TempDir Path workspace) throws IOException {
        Files.createDirectories(workspace.resolve("m/target/surefire-reports/TEST-Dir.xml"));
        assertThat(message(workspace)).contains("TEST-Dir.xml").doesNotContain("counted");
    }

    @Test
    void aReportsDirectoryThatCannotBeEnteredIsAFailure(@TempDir Path workspace) throws IOException {
        report(workspace, "m", "surefire", "A", 1, ok("p.A", "a()"));
        var directory = workspace.resolve("m/target/surefire-reports");

        Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("---------"));
        try {
            assumeThat(Files.isReadable(directory)).as("running as root, mode 000 does not hide a directory").isFalse();
            assertThat(message(workspace)).doesNotContain("counted");
        } finally {
            Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
    }

    @Test
    void aWorkspaceThatIsNotThereIsAFailureNotZero(@TempDir Path root) {
        assertThat(message(root.resolve("gone"))).doesNotContain("counted");
    }
}
