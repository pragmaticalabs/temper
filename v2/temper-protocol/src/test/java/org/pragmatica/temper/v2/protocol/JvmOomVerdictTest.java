package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.record.MutateBlock;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.verdict.CauseTable;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;

/// #484, red first (stage A). CTO ruling: a non-zero exit with a JVM `OutOfMemoryError` in the build's log seals `FAILED(oom)` with the NEW cause `oom-jvm` (separate from `oom-own`, the kernel's kill); an `OutOfMemoryError` string inside a PASSING run does not change the verdict.
/// The signal reaches the record as the cause's leading reason (`oom-jvm; ...`), the channel `bootstrap` and `deps-unresolved` use (a MARKED GUESS; `JvmOomCauseTest` pins the agent side). `TicketCause.OOM_JVM` does not exist at b0538997b, so the tests name it by its wire text
/// (`TicketCause.ticketCause("oom-jvm")`): they fail at RUN time, each for its own reason, and not at compile time. Kernel evidence wins: an own kill under a non-zero exit stays `oom-own` whatever the cause text says.
class JvmOomVerdictTest {
    private static final String SIGNAL = "oom-jvm; java.lang.OutOfMemoryError: Java heap space";

    private static MutateBlock noRows() {
        return MutateBlock.mutateBlock(List.of()).unwrap();
    }

    private static TicketRecord build(WindowKills window, long kills, int exit, String cause) {
        return Rec.rec().exited(exit).window(window).ownOomKill(kills).cause(cause).build();
    }

    private static TicketRecord control(String cause) {
        return Rec.rec().spec(Specs.mutate()).exited(16).window(WindowKills.NONE).testcases(0, 0).mutate(noRows()).cause(cause).build();
    }

    /// RED at b0538997b: the verdict reads `FAILED(rc)` (a build exited non-zero, no own kill).
    @Test
    void aBuildExitedNonZeroWithTheJvmOomeSignal_isFailedOom() {
        var record = build(WindowKills.NONE, 0, 6, SIGNAL);

        assertThat(VerdictRules.verdict(record).unwrap().text()).isEqualTo("FAILED(oom)");
    }

    /// RED at b0538997b: the verdict reads `FAILED(control-red)`, and the cause name `oom-jvm` is unknown (`Unknown cause: oom-jvm`), so `TicketCause.ticketCause` fails.
    @Test
    void aMutateControlExited16WithTheJvmOomeSignal_isFailedOomWithCauseOomJvm() {
        var record = control(SIGNAL);
        var verdict = VerdictRules.verdict(record).unwrap();

        assertThat(verdict.text()).isEqualTo("FAILED(oom)");
        assertThat(CauseTable.cause(record, verdict)).isEqualTo(TicketCause.ticketCause("oom-jvm").unwrap());
    }

    /// RED at b0538997b: `TicketCause.ticketCause("oom-jvm")` fails (no such cause); after the fix the cause is `oom-jvm`, and it is not `oom-own`.
    @Test
    void theCauseOfAJvmOomBuild_isOomJvm_neverOomOwn() {
        var record = build(WindowKills.NONE, 0, 6, SIGNAL);
        var verdict = VerdictRules.verdict(record).unwrap();

        assertThat(CauseTable.cause(record, verdict)).isEqualTo(TicketCause.ticketCause("oom-jvm").unwrap());
        assertThat(CauseTable.cause(record, verdict)).isNotEqualTo(TicketCause.OOM_OWN);
    }

    /// MUST-NOT (passes at base): an exit 0 never reads the signal, even with the text in its cause: it stays `PASSED` with cause `none`.
    @Test
    void aPassingRunKeepsItsVerdictAndCause_whateverTheLogSaid() {
        var record = Rec.rec().cause(SIGNAL).build();
        var verdict = VerdictRules.verdict(record).unwrap();

        assertThat(verdict.text()).isEqualTo("PASSED");
        assertThat(CauseTable.cause(record, verdict)).isEqualTo(TicketCause.NONE);
    }

    /// MUST-NOT (passes at base): the kernel's own kill under a non-zero exit stays `oom-own`: window `own`, own kill > 0 wins over the log's signal, for a build and a mutate control alike.
    @Test
    void anOwnKernelKillStaysOomOwn_overTheJvmOomeSignal() {
        var record = build(WindowKills.OWN, 1, 6, SIGNAL);
        var verdict = VerdictRules.verdict(record).unwrap();

        assertThat(verdict.text()).isEqualTo("FAILED(oom)");
        assertThat(CauseTable.cause(record, verdict)).isEqualTo(TicketCause.OOM_OWN);

        var controlRecord = Rec.rec().spec(Specs.mutate()).exited(16).window(WindowKills.OWN).ownOomKill(1).testcases(0, 0).mutate(noRows()).cause(SIGNAL).build();
        var controlVerdict = VerdictRules.verdict(controlRecord).unwrap();

        assertThat(controlVerdict.text()).isEqualTo("FAILED(oom)");
        assertThat(CauseTable.cause(controlRecord, controlVerdict)).isEqualTo(TicketCause.OOM_OWN);
    }

    /// MUST-NOT (passes at base): without the signal the same records read as before.
    @Test
    void withoutTheSignalTheRecordsReadAsBefore() {
        assertThat(VerdictRules.verdict(build(WindowKills.NONE, 0, 6, "Maven exited non-zero; FAILURE modules: app")).unwrap().text()).isEqualTo("FAILED(rc)");
        assertThat(VerdictRules.verdict(control("none")).unwrap().text()).isEqualTo("FAILED(control-red)");
    }

    /// SEAL: a build with failed testcases and the signal is `FAILED(oom)`, not `FAILED(tests)`: rule 4 comes before rule 6.
    @Test
    void aBuildWithFailedTestcasesAndTheJvmOomeSignal_isFailedOom() {
        var record = Rec.rec().exited(6).testcases(40, 3).cause(SIGNAL).build();

        assertThat(VerdictRules.verdict(record).unwrap().text()).isEqualTo("FAILED(oom)");
    }

    /// MUST-NOT: only the LEADING reason is the signal: a cause that mentions `oom-jvm` after another reason reads as before.
    @Test
    void aCauseThatOnlyMentionsOomJvmAfterAnotherReason_isNotTheSignal() {
        var record = build(WindowKills.NONE, 0, 6, "deps-unresolved; oom-jvm");

        assertThat(VerdictRules.verdict(record).unwrap().text()).isEqualTo("FAILED(rc)");
    }

    /// The reason after the leading `oom-jvm` is free text: the leading reason alone is read.
    @Test
    void theLeadingReasonIsRead_whateverFollowsIt() {
        var record = build(WindowKills.NONE, 0, 9, "oom-jvm");

        assertThat(VerdictRules.verdict(record).unwrap().text()).isEqualTo("FAILED(oom)");
        assertThat(CauseTable.cause(record, VerdictRules.verdict(record).unwrap())).isEqualTo(TicketCause.OOM_JVM);
    }
}
