package org.pragmatica.temper.v2.agent.manifest;

import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.ReportedClasses;
import org.pragmatica.temper.v2.agent.report.LaunchMarker;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.Summary;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.temper.v2.agent.manifest.CollectorFixture.SPEC;
import static org.pragmatica.temper.v2.agent.manifest.CollectorFixture.pomStep;
import static org.pragmatica.temper.v2.agent.manifest.CollectorFixture.pom;
import static org.pragmatica.temper.v2.agent.manifest.CollectorFixture.testClass;
import static org.pragmatica.temper.v2.agent.manifest.CollectorFixture.write;
import static org.pragmatica.temper.v2.agent.adapter.ManifestCollector.manifestCollector;

/// I3 at the record (S33, FI13; G12): the whole path a run takes. A workspace compiled A and B, the build exited 0 and A's
/// tests passed; B left no report. The manifest the collector and the reports yield, written into the record, reads
/// `FAILED(missing-classes)` through the verdict rules; with B's report it reads `PASSED`.
class ManifestRecordTest {
    private static final LaunchMarker EVERY = LaunchMarker.launchMarker(1).unwrap();
    private static final UtcInstant T = UtcInstant.utcInstant("2026-12-02T10:00:00Z").unwrap();

    @TempDir
    Path workspace;
    @TempDir
    Path out;

    private String verdictOfARun() {
        pomStep(workspace, out, 0, Option.some(pom(workspace)));

        var outcome = manifestCollector(out).expected(workspace, SPEC).unwrap();
        var entries = ((ManifestOutcome.Computed) outcome).entries();
        var reported = ReportedClasses.read(workspace, EVERY).unwrap();
        var record = TicketRecord.ticketRecord(TicketId.fromWire("t10000000001"),
                                               none(),
                                               "host-1",
                                               1,
                                               "agent-1",
                                               T,
                                               some(T),
                                               some(T),
                                               some(T),
                                               none(),
                                               Exit.Exited.exited(0),
                                               some(0),
                                               false,
                                               WindowKills.NONE,
                                               WindowDeltas.quiet(),
                                               Counts.counts(Counts.PluginCount.pluginCount(2, 0), Counts.PluginCount.pluginCount(0, 0)),
                                               ManifestResults.manifestResult(entries, reported),
                                               Summary.empty(),
                                               none(),
                                               none(),
                                               none(),
                                               none(),
                                               none(),
                                               none(),
                                               none(),
                                               none(),
                                               none()).unwrap();

        return VerdictRules.verdict(record).unwrap().text();
    }

    private void report(String name, int tests) {
        var cases = new StringBuilder();

        for (var i = 0; i < tests; i++) {
            cases.append("<testcase name=\"t").append(i).append("\" classname=\"").append(name).append("\"/>");
        }

        write(workspace.resolve("target/surefire-reports/TEST-" + name + ".xml"),
              "<testsuite name=\"" + name + "\" tests=\"" + tests + "\">" + cases + "</testsuite>");
    }

    @Test
    void aClassThatWasCompiledAndLeftNoReportFailsAnOtherwiseGreenRun() {
        testClass(workspace.resolve("target/test-classes"), SyntheticClass.testClass("p.ATest"));
        testClass(workspace.resolve("target/test-classes"), SyntheticClass.testClass("p.BTest"));
        report("p.ATest", 2);

        assertThat(verdictOfARun()).isEqualTo("FAILED(missing-classes)");
    }

    @Test
    void everyCompiledClassReportedIsPassed() {
        testClass(workspace.resolve("target/test-classes"), SyntheticClass.testClass("p.ATest"));
        testClass(workspace.resolve("target/test-classes"), SyntheticClass.testClass("p.BTest"));
        report("p.ATest", 1);
        report("p.BTest", 1);

        assertThat(verdictOfARun()).isEqualTo("PASSED");
    }

    /// Smoke yuea1lzzlxu9: a `@Nested` class reports inside its outer class's file, under its own binary name or its display text.
    @Test
    void aNestedClassReportedUnderItsOuterFileWithADisplayTextClassnameIsPassed() {
        testClass(workspace.resolve("target/test-classes"), SyntheticClass.type("p.OuterTest"));
        testClass(workspace.resolve("target/test-classes"), SyntheticClass.testClass("p.OuterTest$In").nestedIn("p.OuterTest").displayName("Shown"));
        write(workspace.resolve("target/surefire-reports/TEST-p.OuterTest.xml"),
              "<testsuite name=\"p.OuterTest\" tests=\"1\"><testcase name=\"t\" classname=\"Shown\"/></testsuite>");

        assertThat(verdictOfARun()).isEqualTo("PASSED");
    }
}
