package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.adapter.AgentSeams;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.unit.FindingsSource;
import org.pragmatica.temper.v2.agent.unit.RecordFindings;
import org.pragmatica.temper.v2.agent.unit.UnitError;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Sealed;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.Counts.PluginCount;
import org.pragmatica.temper.v2.protocol.record.ManifestResult;
import org.pragmatica.temper.v2.protocol.record.Summary;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.NetMode;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;

/// C-SEAL-FINDINGS: the seal ALWAYS reaches a terminal record. A unit that never ran seals `no run` and its source is not asked; an ended
/// unit whose source has none seals `not produced`; one whose source fails seals `unreadable: <cause>`. In every case the record is durable, the
/// result is the `Sealed` the poll lists in `sealed[]`, the unit is released, and the verdict of the record is never a PASS (the verdict, not the
/// seal, decides what absent findings mean: `VerdictRules` rule 10). Each of these is red at the head where a source with none failed the seal.
class SealWithoutFindingsTest {
    private static final String ENDED = UnitShowFixture.ended("success", "exited", 0);
    private static final TicketId ID = SealFixture.TICKET;
    private static final RecordFindings GREEN = RecordFindings.recordFindings(Counts.counts(PluginCount.pluginCount(5, 0), PluginCount.pluginCount(0, 0)),
                                                                              ManifestResult.unspecified(),
                                                                              Summary.empty());

    /// A source that remembers it was asked and has nothing.
    private static final class Asked implements FindingsSource {
        final List<TicketId> asked = new ArrayList<>();

        @Override
        public Result<RecordFindings> findings(TicketId id, Option<Spec> spec) {
            asked.add(id);
            return UnitError.FindingsNotProduced.findingsNotProduced(id.value()).result();
        }
    }

    private static Option<Spec> spec(JobKind kind, String arg) {
        return Option.some(Spec.spec("pragmaticalabs/temper",
                                     "0123456789abcdef0123456789abcdef01234567",
                                     kind,
                                     List.of(arg),
                                     List.of(),
                                     List.of(),
                                     Option.none(),
                                     1,
                                     false,
                                     List.of(),
                                     false,
                                     NetMode.HOST,
                                     Option.none())
                              .unwrap());
    }

    private static String text(SealFixture fixture) {
        return new String(fixture.written.getFirst().bytes(), StandardCharsets.UTF_8);
    }

    private static TicketRecord record(SealFixture fixture) {
        return BookStores.MAPPER.readString(text(fixture), TicketRecord.class).unwrap();
    }

    private static void assertDurableAndReleased(SealFixture fixture, Result<Sealed> sealed) {
        assertThat(sealed.isSuccess()).as("the seal").isTrue();
        assertThat(fixture.written).as("the record written").hasSize(1);
        assertThat(sealed.unwrap()).as("what sealed[] lists").isEqualTo(Sealed.sealed(ID, fixture.written.getFirst().hash()));
        assertThat(fixture.events).as("the unit is released after the record").contains("stop");
    }

    @Test
    void aUnitThatNeverRan_sealsNoRun_andTheSourceIsNotAsked(@TempDir Path root) {
        var asked = new Asked();
        var fixture = SealFixture.of(root, UnitShowFixture.failedToStart()).ownGone().findings(asked);

        var sealed = fixture.sealer().seal(fixture.job(false));

        assertDurableAndReleased(fixture, sealed);
        assertThat(text(fixture)).contains("no run");
        assertThat(asked.asked).as("the source asked").isEmpty();
    }

    @Test
    void anEndedUnitWhoseSourceHasNone_sealsNotProduced_andIsNeverAPass(@TempDir Path root) {
        var fixture = SealFixture.of(root, ENDED).findings((id, spec) -> UnitError.FindingsNotProduced.findingsNotProduced(id.value()).result());

        var sealed = fixture.sealer().seal(fixture.job(false));

        assertDurableAndReleased(fixture, sealed);
        assertThat(text(fixture)).contains("not produced");
        assertThat(VerdictRules.verdict(record(fixture)).unwrap().text()).as("the verdict of an exited(0) with no findings").isEqualTo("LOST(findings-absent)");
    }

    @Test
    void anEndedUnitWhoseSourceFails_sealsUnreadableWithTheCause_andIsNeverAPass(@TempDir Path root) {
        var fixture = SealFixture.of(root, ENDED).findings((id, spec) -> Causes.cause("reports.xml is cut off").result());

        var sealed = fixture.sealer().seal(fixture.job(false));

        assertDurableAndReleased(fixture, sealed);
        assertThat(text(fixture)).contains("unreadable: reports.xml is cut off");
        assertThat(VerdictRules.verdict(record(fixture)).unwrap().text()).isEqualTo("LOST(findings-absent)");
    }

    /// C-SEAL-FINDINGS-A: an exec unit that runs no test goal expects no findings. The seal records `not expected` without asking the source,
    /// the record is durable and listed, and its verdict is a PASS.
    @Test
    void anExecUnitThatRunsNoTestGoal_sealsNotExpected_theSourceIsNotAsked_andIsAPass(@TempDir Path root) {
        var asked = new Asked();
        var fixture = SealFixture.of(root, ENDED).findings(asked);

        var sealed = fixture.sealer().seal(fixture.job(false, spec(JobKind.EXEC, "compile")));

        assertDurableAndReleased(fixture, sealed);
        assertThat(text(fixture)).contains("not expected");
        assertThat(asked.asked).as("the source asked").isEmpty();
        assertThat(VerdictRules.verdict(record(fixture)).unwrap().text()).isEqualTo("PASSED");
    }

    /// The other way: a test goal whose source has none is still `LOST(findings-absent)`.
    @Test
    void aTestGoalWhoseSourceHasNone_isStillLostFindingsAbsent(@TempDir Path root) {
        var asked = new Asked();
        var fixture = SealFixture.of(root, ENDED).findings(asked);

        var sealed = fixture.sealer().seal(fixture.job(false, spec(JobKind.BUILD, "verify")));

        assertDurableAndReleased(fixture, sealed);
        assertThat(text(fixture)).contains("not produced");
        assertThat(asked.asked).as("the source asked").containsExactly(ID);
        assertThat(VerdictRules.verdict(record(fixture)).unwrap().text()).isEqualTo("LOST(findings-absent)");
    }

    /// And a test goal whose findings are read is a PASS, as before.
    @Test
    void aTestGoalWhoseFindingsAreRead_isAPass(@TempDir Path root) {
        var fixture = SealFixture.of(root, ENDED).findings((id, spec) -> Result.success(GREEN));

        fixture.sealer().seal(fixture.job(false, spec(JobKind.BUILD, "verify"))).unwrap();

        assertThat(VerdictRules.verdict(record(fixture)).unwrap().text()).isEqualTo("PASSED");
        assertThat(text(fixture)).doesNotContain("not expected").doesNotContain("not produced");
    }

    /// The control: the same unit with findings read is a PASS, so the verdict above is the absence's doing and not the fixture's.
    @Test
    void theSameUnitWithFindingsRead_isAPass(@TempDir Path root) {
        var fixture = SealFixture.of(root, ENDED).findings((id, spec) -> Result.success(GREEN));

        fixture.sealer().seal(fixture.job(false)).unwrap();

        assertThat(VerdictRules.verdict(record(fixture)).unwrap().text()).isEqualTo("PASSED");
        assertThat(text(fixture)).doesNotContain("findingsAbsent").doesNotContain("not produced");
    }

    /// The production seams read the reports of the unit's own workspace: through `AgentMain` an ended unit whose workspace is not there seals `unreadable` (never a zero, never `not
    /// produced`), is released, and is listed under `sealed[]` of the next poll, once. (The fake host's unit never leaves, so the second poll's release retry of a durable record,
    /// `SealSweep.released`, stops it again: that retry is the sweep's design for a unit still loaded, which is why the stop is counted after the first poll only.)
    @Test
    void throughTheProductionWiring_anEndedUnitWithNoWorkspaceSealsUnreadable_andTheNextPollListsIt(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws IOException {
        var host = SealFixture.of(root, ENDED);
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root(), AgentSeams.production().findings());
        var sent = new ArrayList<PollBody>();

        wiring.started(ID, host.windows().baseline().unwrap());
        var loop = wiring.loopSending(WiredFixture.quiet(hostRoot), sent, ProductionWiringFixture.running(List.of(ID)), ProductionWiringFixture.running(List.of(ID)));
        loop.pollOnce().unwrap();

        assertThat(wiring.has(ID, BookPaths.SEALED)).as("record.json").isTrue();
        assertThat(wiring.has(ID, BookPaths.DURABLE)).as("record.durable").isTrue();
        assertThat(wiring.stop.stopped).as("released by the seal's poll").containsExactly(ID);

        loop.pollOnce().unwrap();

        assertThat(sent.getLast().sealed()).extracting(Sealed::id).containsExactly(ID);
        assertThat(StartPathFixture.recordOf(wiring).findingsAbsent().map(absent -> absent.reason()).or("")).startsWith("unreadable: ");
    }
}
