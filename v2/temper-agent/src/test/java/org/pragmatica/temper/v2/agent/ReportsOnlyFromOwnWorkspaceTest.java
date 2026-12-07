package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.ReportCounter;

import static org.pragmatica.temper.v2.agent.ReportFixture.EVERY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.ReportFixture.ok;
import static org.pragmatica.temper.v2.agent.ReportFixture.report;

/// I1 (VR2, TK3): no stale report is counted. The count reads the ticket's workspace and nothing above or beside it.
class ReportsOnlyFromOwnWorkspaceTest {
    @Test
    void anOldReportInTheWorkspacesParentIsNotCountedAndTheOneInsideIs(@TempDir Path ticket) throws IOException {
        var workspace = ticket.resolve("ws");
        var stale = report(ticket, ".", "surefire", "Old", 4, ok("p.Old", "a()"), ok("p.Old", "b()"), ok("p.Old", "c()"), ok("p.Old", "d()"));

        Files.setLastModifiedTime(stale, FileTime.from(Instant.parse("2000-01-01T00:00:00Z")));
        report(workspace, "m", "surefire", "Own", 2, ok("p.Own", "a()"), ok("p.Own", "b()"));
        var tally = ReportCounter.tally(workspace, EVERY).unwrap();

        assertThat(tally.counts().surefire().testcases()).isEqualTo(2);
        assertThat(tally.counts().testcases()).isEqualTo(2);
    }

    @Test
    void aSiblingWorkspaceIsNotCountedEither(@TempDir Path ticket) {
        report(ticket.resolve("ws"), "m", "surefire", "Own", 1, ok("p.Own", "a()"));
        report(ticket.resolve("ws-other"), "m", "surefire", "Other", 1, ok("p.Other", "a()"));
        assertThat(ReportCounter.tally(ticket.resolve("ws"), EVERY).unwrap().counts().testcases()).isEqualTo(1);
    }
}
