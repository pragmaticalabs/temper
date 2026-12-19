package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.adapter.ReportFindings;
import org.pragmatica.temper.v2.agent.mutate.Edits;
import org.pragmatica.temper.v2.agent.mutate.MutantBuild;
import org.pragmatica.temper.v2.agent.mutate.MutantBuild.BuildEnd;
import org.pragmatica.temper.v2.agent.mutate.MutateDriver;
import org.pragmatica.temper.v2.agent.mutate.MutateEnd;
import org.pragmatica.temper.v2.agent.mutate.MutateJob;
import org.pragmatica.temper.v2.agent.mutate.OwnRun;
import org.pragmatica.temper.v2.agent.mutate.adapter.DiskRowSink;
import org.pragmatica.temper.v2.agent.unit.RecordBuilder;
import org.pragmatica.temper.v2.agent.unit.RecordFindings;
import org.pragmatica.temper.v2.agent.unit.SealFacts;
import org.pragmatica.temper.v2.agent.window.JobMemory;
import org.pragmatica.temper.v2.agent.window.Window;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.FindingsAbsent;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.MutantDef;
import org.pragmatica.temper.v2.protocol.spec.NetMode;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.FailureKind;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;

/// #497: a control-red mutate record carries the control's evidence. The production sequence: the driver ends its red control with exit 16 and seals the control's testcase counts and failing tests
/// beside the rows (`DiskRowSink`), then the seal's `ReportFindings` reads them for rc 16. The verdict, the exit code and the empty mutant rows of a control-red are what they were (`Control.recordable`);
/// a control file that is missing or unreadable degrades to the record without evidence, never to another verdict.
class ControlRedSealsItsEvidenceTest {
    private static final TicketId ID = TicketId.fromWire("abcdefghij12");
    private static final List<String> TWO_FAILURES = List.of("org.x.MountClaimTest#claims", "org.x.MountClaimTest#releases");

    private static Spec mutate() {
        return Spec.spec("pragmaticalabs/temper", StartPathFixture.HEAD, JobKind.MUTATE, List.of("compile"), List.of(), List.of(), Option.none(), 1, false, List.of("m1", "m2"), false, NetMode.HOST, Option.some(3600)).unwrap();
    }

    private static Path run(Path out) throws IOException {
        var run = Files.createDirectories(out.resolve(ID.value()));

        Files.createDirectories(run.resolve("runs"));
        Files.writeString(run.resolve("marker"), "1000\n");

        return run;
    }

    private static MutateEnd driven(Path run, OwnRun control) {
        MutantBuild builds = (_, _, _) -> Result.success(BuildEnd.buildEnd(control, false, 2_000_000L, 1_000L));
        var driver = MutateDriver.mutateDriver(new NoEdits(), builds, DiskRowSink.diskRowSink(run.resolve("rows")), _ -> Result.success(Unit.unit()));
        var job = MutateJob.mutateJob(List.of(MutantDef.mutantDef("m1", "src/A.java", "a", "b", List.of("MountClaimTest"))), List.of("mvn", "test"), "").unwrap();

        return driver.run(job).unwrap();
    }

    private static TicketRecord sealed(Path out, Path workspaces) throws IOException {
        Files.createDirectories(workspaces.resolve(ID.value()));

        var found = ReportFindings.reportFindings(workspaces, out, _ -> {})
                                  .findings(ID, Option.some(mutate()))
                                  .fold(cause -> RecordFindings.absent(FindingsAbsent.unreadable(cause.message())), findings -> findings);
        var at = UtcInstant.fromWire("2026-12-07T08:00:00Z");
        var window = Window.window(WindowKills.NONE, new WindowDeltas(0, List.of(), 0, 0, 0, 0, 0, false, false));

        return RecordBuilder.recordBuilder(ID, "host", 1, "agent", at, Option.some(mutate()), false)
                            .record(SealFacts.sealFacts(Exit.Exited.exited(16), Option.some(at), Option.some(at), window, JobMemory.absent()), found, Option.none(), Option.none())
                            .unwrap();
    }

    private static OwnRun twoFailing() {
        return OwnRun.ownRun(1, Map.of("org.x.MountClaimTest", 5, "org.x.OtherTest", 3), TWO_FAILURES, false);
    }

    @Test
    void aControlWithTwoFailingTests_sealsControlRed_withItsCountsAndBothTestsNamed(@TempDir Path out, @TempDir Path workspaces) throws IOException {
        var end = driven(run(out), twoFailing());
        var record = sealed(out, workspaces);

        assertThat(end.exitCode()).as("exit 16: the control-red code, unchanged").isEqualTo(16);
        assertThat(VerdictRules.verdict(record).unwrap()).as("the verdict is kept").isEqualTo(Verdict.Failed.failed(FailureKind.CONTROL_RED));
        assertThat(record.counts().testcases()).as("the control's testcases, not 0/0").isEqualTo(8);
        assertThat(record.summary().failures()).as("both failing tests named").containsExactlyElementsOf(TWO_FAILURES);
        assertThat(record.mutate().unwrap().rows()).as("the mutant rows of a control-red stay empty").isEmpty();
    }

    @Test
    void aMissingControlFile_degradesToTheRecordWithoutEvidence_andKeepsTheVerdict(@TempDir Path out, @TempDir Path workspaces) throws IOException {
        run(out);

        var record = sealed(out, workspaces);

        assertThat(VerdictRules.verdict(record).unwrap()).isEqualTo(Verdict.Failed.failed(FailureKind.CONTROL_RED));
        assertThat(record.counts().testcases()).isZero();
        assertThat(record.summary().failures()).isEmpty();
    }

    @Test
    void anUnreadableControlFile_degradesToTheRecordWithoutEvidence_andKeepsTheVerdict(@TempDir Path out, @TempDir Path workspaces) throws IOException {
        Files.writeString(run(out).resolve("control.json"), "not json");

        var record = sealed(out, workspaces);

        assertThat(VerdictRules.verdict(record).unwrap()).isEqualTo(Verdict.Failed.failed(FailureKind.CONTROL_RED));
        assertThat(record.counts().testcases()).isZero();
        assertThat(record.summary().failures()).isEmpty();
    }

    private static final class NoEdits implements Edits {
        @Override
        public Result<Original> apply(MutantDef definition) {
            return Causes.cause("a red control applies no mutant").result();
        }

        @Override
        public Result<Unit> restore(Original original) {
            return Causes.cause("a red control restores nothing").result();
        }
    }
}
