package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.ReportFindings;
import org.pragmatica.temper.v2.agent.unit.RecordBuilder;
import org.pragmatica.temper.v2.agent.unit.RecordFindings;
import org.pragmatica.temper.v2.agent.unit.SealFacts;
import org.pragmatica.temper.v2.agent.window.JobMemory;
import org.pragmatica.temper.v2.agent.window.Window;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.FindingsAbsent;
import org.pragmatica.temper.v2.protocol.record.MutantOutcome;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.NetMode;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.assertj.core.api.Assertions.assertThat;

/// C-MUTATE-WIRE-2: the record's `mutate` block is what the driver sealed in `<out>/<id>/rows` (`DiskRowSink`'s `{id, outcome}` files), read by the production `ReportFindings` and carried by `RecordBuilder`.
/// A whole row only: a `.tmp` left by a sealing that did not finish is not a row. A row that cannot be read is the seal's degrade (`unreadable`), never a block missing a mutant without a word.
class MutateRowsBecomeTheMutateBlockTest {
    private static final TicketId ID = TicketId.fromWire("abcdefghij12");

    private static Spec mutate() {
        return Spec.spec("pragmaticalabs/temper", StartPathFixture.HEAD, JobKind.MUTATE, List.of("compile"), List.of(), List.of(), Option.none(), 1, false, List.of("m1", "m2"), false, NetMode.HOST, Option.some(3600)).unwrap();
    }

    private static Path run(Path out) throws IOException {
        var run = Files.createDirectories(out.resolve(ID.value()));

        Files.createDirectories(run.resolve("runs"));

        Files.writeString(run.resolve("marker"), "1000\n");

        return run;
    }

    private static TicketRecord sealed(Path out, Path workspaces, Exit exit) throws IOException {
        return sealed(out, workspaces, exit, _ -> {});
    }

    private static TicketRecord sealed(Path out, Path workspaces, Exit exit, java.util.function.Consumer<String> log) throws IOException {
        Files.createDirectories(workspaces.resolve(ID.value()));

        var found = ReportFindings.reportFindings(workspaces, out, log)
                                  .findings(ID, Option.some(mutate()))
                                  .fold(cause -> RecordFindings.absent(FindingsAbsent.unreadable(cause.message())), findings -> findings);
        var at = UtcInstant.fromWire("2026-12-07T08:00:00Z");
        var window = Window.window(WindowKills.NONE, new WindowDeltas(0, List.of(), 0, 0, 0, 0, 0, false, false));

        return RecordBuilder.recordBuilder(ID, "host", 1, "agent", at, Option.some(mutate()), false)
                            .record(SealFacts.sealFacts(exit, Option.some(at), Option.some(at), window, JobMemory.absent()), found, Option.none(), Option.none())
                            .unwrap();
    }

    @Test
    void theSealedRowsAreTheBlock_andAHalfWrittenTmpIsNotARow(@TempDir Path out, @TempDir Path workspaces) throws IOException {
        var rows = Files.createDirectories(run(out).resolve("rows"));

        Files.writeString(rows.resolve("m1.json"), "{\"id\":\"m1\",\"outcome\":\"RED\"}");
        Files.writeString(rows.resolve("m2.json"), "{\"id\":\"m2\",\"outcome\":\"SURVIVED\"}");
        Files.writeString(rows.resolve("m3.json.tmp"), "{\"id\":\"m3\",\"outc");

        var record = sealed(out, workspaces, Exit.Exited.exited(0));

        assertThat(record.mutate().isPresent()).as("the mutate block; findings absent: " + record.findingsAbsent()).isTrue();
        assertThat(record.mutate().unwrap().rows()).containsExactlyInAnyOrderEntriesOf(Map.of("m1", MutantOutcome.RED, "m2", MutantOutcome.SURVIVED));
        assertThat(record.findingsAbsent().isPresent()).as("findings absent: " + record.findingsAbsent()).isFalse();
    }

    /// #539: the 2 MB log tail holds the last mutant only, but every sealed row carries its killers, so the record names each mutant's killing tests.
    @Test
    void everyMutantsKiller_reachesTheRecord_whenTheLogIsTruncatedToTheLastMutant(@TempDir Path out, @TempDir Path workspaces) throws IOException {
        var run = run(out);
        var rows = Files.createDirectories(run.resolve("rows"));

        Files.writeString(run.resolve("log"), "...truncated\nmutant m2 RED: org.x.BTest#u\n");
        Files.writeString(rows.resolve("m1.json"), "{\"id\":\"m1\",\"outcome\":\"RED\",\"killers\":[\"org.x.ATest#t\"]}");
        Files.writeString(rows.resolve("m2.json"), "{\"id\":\"m2\",\"outcome\":\"RED\",\"killers\":[\"org.x.BTest#u\"]}");

        var record = sealed(out, workspaces, Exit.Exited.exited(0));
        var json = ProtocolJson.mapper().writeAsString(record).unwrap();

        assertThat(json).contains("\"killers\":{").contains("\"m1\":[\"org.x.ATest#t\"]").contains("\"m2\":[\"org.x.BTest#u\"]");
        assertThat(record.mutate().unwrap().killersOf("m1")).containsExactly("org.x.ATest#t");
    }

    /// A sealed row's killers are ordered and cut by the driver (the expected ones first): reading it back keeps them as written.
    @Test
    void aSealedRowsKillers_reachTheRecordInTheirSealedOrder(@TempDir Path out, @TempDir Path workspaces) throws IOException {
        var rows = Files.createDirectories(run(out).resolve("rows"));

        Files.writeString(rows.resolve("m1.json"),
                          "{\"id\":\"m1\",\"outcome\":\"RED\",\"killers\":[\"z#w\",\"a#1\",\"a#2\",\"a#3\",\"a#4\",\"a#5\"]}");
        Files.writeString(rows.resolve("m2.json"), "{\"id\":\"m2\",\"outcome\":\"SURVIVED\"}");

        var record = sealed(out, workspaces, Exit.Exited.exited(0));

        assertThat(record.mutate().unwrap().killersOf("m1")).containsExactly("z#w", "a#1", "a#2", "a#3", "a#4", "a#5");
    }

    @Test
    void noRowsDirectory_isABlockOfZeroRows_notAMissingBlock(@TempDir Path out, @TempDir Path workspaces) throws IOException {
        run(out);

        var record = sealed(out, workspaces, Exit.Exited.exited(16));

        assertThat(record.mutate().isPresent()).as("the mutate block of a run that sealed no row; findings absent: " + record.findingsAbsent()).isTrue();
        assertThat(record.mutate().unwrap().rows()).isEmpty();
    }

    @Test
    void aRowThatCannotBeRead_isUnreadableFindings_andNoBlock(@TempDir Path out, @TempDir Path workspaces) throws IOException {
        var rows = Files.createDirectories(run(out).resolve("rows"));

        Files.writeString(rows.resolve("m1.json"), "{\"id\":\"m1\",\"outcome\":\"RED\"}");
        Files.writeString(rows.resolve("m2.json"), "not json");

        var record = sealed(out, workspaces, Exit.Exited.exited(0));

        assertThat(record.findingsAbsent().isPresent()).as("a corrupt row is unreadable findings").isTrue();
        assertThat(record.mutate().isPresent()).as("no block from a corrupt row").isFalse();
    }

    /// C-V278-R1 item 4: a row for an id the spec does not name is never a verdict row of the record: it is dropped, and the read says so (the log names the id and why).
    @Test
    void aRowForAnIdTheSpecDoesNotName_isDropped_andTheLogNamesIt(@TempDir Path out, @TempDir Path workspaces) throws IOException {
        var rows = Files.createDirectories(run(out).resolve("rows"));
        var logged = new java.util.ArrayList<String>();

        Files.writeString(rows.resolve("m1.json"), "{\"id\":\"m1\",\"outcome\":\"RED\"}");
        Files.writeString(rows.resolve("m2.json"), "{\"id\":\"m2\",\"outcome\":\"SURVIVED\"}");
        Files.writeString(rows.resolve("m9.json"), "{\"id\":\"m9\",\"outcome\":\"RED\"}");

        var record = sealed(out, workspaces, Exit.Exited.exited(0), logged::add);

        assertThat(record.mutate().unwrap().rows()).as("no m9 row: the spec names m1 and m2").containsOnlyKeys("m1", "m2");
        assertThat(logged).as("the log names the dropped id").anyMatch(line -> line.contains("m9") && line.contains("not in the spec"));
    }
}
