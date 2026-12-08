package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.ReportFindings;
import org.pragmatica.temper.v2.agent.unit.RecordFindings;
import org.pragmatica.temper.v2.protocol.record.TicketId;

/// The findings of one ended run as the agent reads them: the ticket's workspace `<root>/ws/<id>`, its out directory `<root>/out/<id>` holding the launch marker the unit wrote (the epoch in nanoseconds, as text), and
/// report files planted with an mtime relative to that marker. Production code is reached only through `ReportFindings.findings`.
final class RunFindingsFixture {
    static final TicketId ID = TicketId.fromWire("t10000000001");

    private final Instant launched = Instant.now().minus(Duration.ofMinutes(10));
    final Path workspace;
    final Path out;
    private final Path root;

    RunFindingsFixture(Path root) {
        this.root = root;
        workspace = root.resolve("ws").resolve(ID.value());
        out = root.resolve("out").resolve(ID.value());
    }

    /// The marker the unit wrote at its launch.
    RunFindingsFixture marked() {
        ReportFixture.text(out.resolve("runs").resolve("1").resolve("exit"), "0\n");
        ReportFixture.text(out.resolve("marker"), (launched.getEpochSecond() * 1_000_000_000L + launched.getNano()) + "\n");

        return this;
    }

    /// A report under `<workspace>/<module>/target/surefire-reports`, written by the run (an mtime after the marker).
    Path fresh(String module, String file, String xml) {
        return stamped(ReportFixture.text(report(module, file), xml), Duration.ofMinutes(1));
    }

    /// The same, but already in the repository when the run started (an mtime before the marker).
    Path committed(String module, String file, String xml) {
        return stamped(ReportFixture.text(report(module, file), xml), Duration.ofMinutes(-60));
    }

    Path report(String module, String file) {
        return workspace.resolve(module).resolve("target").resolve("surefire-reports").resolve("TEST-" + file + ".xml");
    }

    Path stamped(Path path, Duration afterTheMarker) {
        try {
            Files.setLastModifiedTime(path, FileTime.from(launched.plus(afterTheMarker)));

            return path;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    Result<RecordFindings> findings() {
        return ReportFindings.reportFindings(root.resolve("ws"), root.resolve("out"), _ -> {}).findings(ID, Option.none());
    }

    static String suite(String name, String... cases) {
        return "<testsuite name=\"" + name + "\" tests=\"" + cases.length + "\">" + String.join("", cases) + "</testsuite>";
    }
}
