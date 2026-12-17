package org.pragmatica.temper.v2.agent.mutate;

import org.pragmatica.temper.v2.protocol.spec.MutantDef;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.mutate.Edits.Original;
import org.pragmatica.temper.v2.agent.mutate.MutantBuild.BuildEnd;
import org.pragmatica.temper.v2.protocol.record.MutateBlock.MutantRow;

/// Fakes and values of the driver tests: one shared ordered log of what the driver did to the edits, the builds and the rows.
final class MutateDriverFixtures {
    static final List<String> EXPECT = List.of("ATest");

    final List<String> log = new ArrayList<>();
    final Map<String, List<String>> argvOf = new HashMap<>();
    final Map<String, BuildEnd> ends = new HashMap<>();
    final List<String> builtWithBound = new ArrayList<>();
    boolean failBuilding;
    boolean failRestore;
    boolean failApply;
    boolean failNote;
    BuildLog.LogErrors logErrors = BuildLog.LogErrors.logErrors(Option.none(), Option.none());

    static BuildEnd green() {
        return BuildEnd.buildEnd(OwnRun.ownRun(0, Map.of("org.x.ATest", 3), List.of(), false), false, 2_000_000L, 1_000L);
    }

    static BuildEnd killed() {
        return BuildEnd.buildEnd(OwnRun.ownRun(1, Map.of("org.x.ATest", 3), List.of("org.x.ATest#t"), false), false, 2_000_000L, 1_000L);
    }

    static BuildEnd survived() {
        return green();
    }

    static BuildEnd red() {
        return BuildEnd.buildEnd(OwnRun.ownRun(1, Map.of("org.x.ATest", 3), List.of("org.x.ATest#t"), false), false, 2_000_000L, 1_000L);
    }

    static MutantDef mutant(String id) {
        return MutantDef.mutantDef(id, "src/" + id + ".java", "a", "b", EXPECT);
    }

    MutateDriver driver() {
        return driver(new FakeNotes());
    }

    MutateDriver driver(Notes notes) {
        return MutateDriver.mutateDriver(new FakeEdits(), new FakeBuild(), new FakeRows(), notes, () -> logErrors);
    }

    static BuildEnd nearMiss() {
        return BuildEnd.buildEnd(OwnRun.ownRun(1, Map.of("org.x.ATest", 3), List.of("org.x.ATest#t(String)"), false), false, 2_000_000L, 1_000L);
    }

    static MutantDef spelledMutant(String id) {
        return MutantDef.mutantDef(id, "src/" + id + ".java", "a", "b", List.of("ATest#t(Path)"));
    }

    List<MutantRow> sealed() {
        return log.stream()
                  .filter(line -> line.startsWith("row "))
                  .map(line -> line.substring(4).split(" "))
                  .map(parts -> MutantRow.mutantRow(parts[0],
                                                    org.pragmatica.temper.v2.protocol.record.MutantOutcome.mutantOutcome(parts[1]).unwrap()))
                  .toList();
    }

    private final class FakeEdits implements Edits {
        @Override
        public Result<Original> apply(MutantDef definition) {
            log.add("apply " + definition.id());

            return failApply
                   ? Causes.cause("old text is not there").result()
                   : Result.success(Original.original(definition.file(), "a", "sha"));
        }

        @Override
        public Result<Unit> restore(Original original) {
            log.add("restore " + original.file());

            return failRestore
                   ? Causes.cause("restore refused").result()
                   : Result.success(Unit.unit());
        }
    }

    private final class FakeBuild implements MutantBuild {
        @Override
        public Result<BuildEnd> build(String mid, List<String> argv, Option<Bound> bound) {
            log.add("build " + mid);
            argvOf.put(mid, argv);
            bound.onPresent(_ -> builtWithBound.add(mid));

            return failBuilding && !mid.equals("control")
                   ? Causes.cause("cannot start").result()
                   : Result.success(ends.getOrDefault(mid, green()));
        }
    }

    private final class FakeNotes implements Notes {
        @Override
        public Result<Unit> note(String line) {
            log.add("note " + line);

            return failNote
                   ? Causes.cause("log is gone").result()
                   : Result.success(Unit.unit());
        }
    }

    private final class FakeRows implements RowSink {
        @Override
        public Result<Unit> seal(MutantRow row) {
            log.add("row " + row.id() + " " + row.outcome().text());

            return Result.success(Unit.unit());
        }

        @Override
        public Result<Unit> sealControlCause(String cause) {
            log.add("cause " + cause);

            return Result.success(Unit.unit());
        }
    }
}
