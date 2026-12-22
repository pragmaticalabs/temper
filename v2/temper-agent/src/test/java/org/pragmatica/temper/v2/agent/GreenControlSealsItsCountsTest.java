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

/// #481: a mutate ticket records the baseline pass's counts. The production sequence: the driver builds its green control, seals the control's testcase counts beside the rows (`DiskRowSink`), builds the
/// mutants, then the seal's `ReportFindings` reads the file; the reports themselves are gone by then (MU3).
class GreenControlSealsItsCountsTest {
    private static final TicketId ID = TicketId.fromWire("abcdefghij12");
    private static final List<String> TWO_FAILURES = List.of("org.x.MountClaimTest#claims", "org.x.MountClaimTest#releases");

    private static Spec mutate() {
        return Spec.spec("pragmaticalabs/temper", StartPathFixture.HEAD, JobKind.MUTATE, List.of("compile"), List.of(), List.of(), Option.none(), 1, false, List.of("m1"), false, NetMode.HOST, Option.some(3600)).unwrap();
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
                            .record(SealFacts.sealFacts(Exit.Exited.exited(0), Option.some(at), Option.some(at), window, JobMemory.absent()), found, Option.none(), Option.none())
                            .unwrap();
    }

    private static OwnRun green() {
        return OwnRun.ownRun(0, Map.of("org.x.MountClaimTest", 5, "org.x.OtherTest", 3), List.of(), false);
    }

    @Test
    void aMutateTicketWhoseBaselineRanEightTestcases_recordsEight_notZero(@TempDir Path out, @TempDir Path workspaces) throws IOException {
        var end = driven(run(out), green());
        var record = sealed(out, workspaces);

        assertThat(end).as("the control was green, the mutants were built").isInstanceOf(MutateEnd.Finished.class);
        assertThat(record.counts().testcases()).as("the baseline pass's testcases (#481), not 0/0").isEqualTo(8);
        assertThat(record.summary().failures()).isEmpty();
    }

    private static final class NoEdits implements Edits {
        @Override
        public Result<Original> apply(MutantDef definition) {
            return Result.success(Original.original("src/A.java", "a", "sha"));
        }

        @Override
        public Result<Unit> restore(Original original) {
            return Result.success(Unit.unit());
        }
    }
}
