package org.pragmatica.temper.v2.protocol;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.pragmatica.json.JsonMapper;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.Summary;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;
import org.pragmatica.temper.v2.protocol.wait.WaitResult;
import org.pragmatica.temper.v2.protocol.wait.WaitSubject;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;

/// Item 1 (checklist): a value type is checked on EVERY way in, not only on its factory: the public canonical constructor and
/// the JSON read are ways in too. Each test names one invariant and tries it through each way; a fix may make the canonical
/// constructor private, make it validating, or make the read refuse: all three pass, a path that hands out the value fails.
/// A JSON test first reads the same text with the invalid part made valid (the control), so a read that fails for another
/// reason cannot pass for the wrong one.
class ValueTypesCheckedTest {
    private static final JsonMapper MAPPER = ProtocolJson.mapper();

    private static boolean built(Probe.Attempt attempt) {
        return attempt.outcome() == Probe.Outcome.BUILT;
    }

    /// The canonical constructor of `sample`'s type with one component replaced.
    private static Probe.Attempt rebuilt(Object sample, String component, Object value) {
        var components = sample.getClass().getRecordComponents();
        var args = new Object[components.length];
        try {
            for (var i = 0; i < components.length; i++) {
                args[i] = components[i].getName().equals(component) ? value : components[i].getAccessor().invoke(sample);
            }
        } catch (ReflectiveOperationException failed) {
            throw new AssertionError(failed);
        }
        return Probe.canonical(sample.getClass(), args);
    }

    private static <T> Object read(String json, Class<T> type) {
        return MAPPER.readString(json, type).fold(cause -> (Object) "READ-FAILED", found -> found);
    }

    private static String json(Object value) {
        return MAPPER.writeAsString(value).unwrap();
    }

    private static Spec spec() {
        return Spec.parse(Raw.build(List.of("verify")), 64 * Raw.GIB).unwrap();
    }

    /// Spec: raw selector, bad sha and a zero repeat are each refused by `parse`. The constructor refuses only what the type needs to exist (#556).
    @Test
    void spec_isCheckedOnTheCanonicalConstructor() {
        var sample = spec();
        assertThat(built(rebuilt(sample, "args", List.of("verify", "-Dtest=X")))).as("raw selector: a submit rule (#556)").isTrue();
        assertThat(built(rebuilt(sample, "args", List.of("verify", "-Dmaven.repo.local=/x")))).as("repo local: a submit rule (#556)").isTrue();
        assertThat(built(rebuilt(sample, "sha", "zz"))).as("sha").isFalse();
        assertThat(built(rebuilt(sample, "repeat", 0))).as("repeat 0").isFalse();
        assertThat(built(rebuilt(sample, "memGiB", some(0)))).as("mem 0: a submit rule (#556)").isTrue();
        assertThat(built(rebuilt(sample, "repo", "no-slash"))).as("repo").isFalse();
    }

    @Test
    void spec_isCheckedOnTheFactoryThatSaysItIs() {
        var repo = "pragmaticalabs/temper";
        var bad = Probe.factory(Spec.class, "spec", repo, Raw.SHA, org.pragmatica.temper.v2.protocol.spec.JobKind.BUILD, List.of("verify", "-Dtest=X"), List.<String>of(),
                                List.<String>of(), Option.<Integer>none(), 1, false, List.<String>of(), false, org.pragmatica.temper.v2.protocol.spec.NetMode.HOST, Option.<Integer>none());
        var shaBad = Probe.factory(Spec.class, "spec", repo, "zz", org.pragmatica.temper.v2.protocol.spec.JobKind.BUILD, List.of("verify"), List.<String>of(),
                                   List.<String>of(), Option.<Integer>none(), 1, false, List.<String>of(), false, org.pragmatica.temper.v2.protocol.spec.NetMode.HOST, Option.<Integer>none());
        assertThat(built(bad)).as("raw selector through spec(...)").isFalse();
        assertThat(built(shaBad)).as("sha through spec(...)").isFalse();
    }

    @Test
    void spec_isCheckedOnJsonRead() {
        var valid = json(spec());
        assertThat(read(valid, Spec.class)).as("control").isEqualTo(spec());
        assertThat(read(valid.replace("\"verify\"", "\"-Dtest=X\""), Spec.class)).as("raw selector: submit refuses it, a stored row reads (#556)").isNotEqualTo("READ-FAILED");
        assertThat(read(valid.replace(Raw.SHA, "zz"), Spec.class)).as("sha").isEqualTo("READ-FAILED");
        assertThat(read(valid.replace("\"repeat\":1", "\"repeat\":0"), Spec.class)).as("repeat 0").isEqualTo("READ-FAILED");
    }

    /// M3: a raw spec with a null part is a refusal, never a NullPointerException out of `parse`.
    @Test
    void parse_neverThrowsOnANullPart() {
        var good = Raw.build(List.of("verify"));
        var nulls = Stream.of(RawSpec.rawSpec(null, Raw.SHA, "build", List.of("verify"), List.of(), List.of(), none(), 1, false, List.of(), false, "host", none()),
                              RawSpec.rawSpec("pragmaticalabs/temper", null, "build", List.of("verify"), List.of(), List.of(), none(), 1, false, List.of(), false, "host", none()),
                              RawSpec.rawSpec("pragmaticalabs/temper", Raw.SHA, null, List.of("verify"), List.of(), List.of(), none(), 1, false, List.of(), false, "host", none()),
                              RawSpec.rawSpec("pragmaticalabs/temper", Raw.SHA, "build", null, List.of(), List.of(), none(), 1, false, List.of(), false, "host", none()),
                              RawSpec.rawSpec("pragmaticalabs/temper", Raw.SHA, "build", java.util.Arrays.asList("verify", null), List.of(), List.of(), none(), 1,
                                              false, List.of(), false, "host", none()),
                              RawSpec.rawSpec("pragmaticalabs/temper", Raw.SHA, "build", List.of("verify"), null, List.of(), none(), 1, false, List.of(), false, "host", none()),
                              RawSpec.rawSpec("pragmaticalabs/temper", Raw.SHA, "build", List.of("verify"), List.of(), List.of(), none(), 1, false, List.of(), false, null, none()),
                              RawSpec.rawSpec("pragmaticalabs/temper", Raw.SHA, "build", List.of("verify"), List.of(), List.of(), none(), 1, false, List.of(), false, "host", null))
                          .toList();
        assertThat(Spec.parse(good, 64 * Raw.GIB).isSuccess()).as("control").isTrue();
        for (var raw : nulls) {
            assertThatCode(() -> assertThat(Spec.parse(raw, 64 * Raw.GIB).isFailure()).as(raw.toString()).isTrue()).doesNotThrowAnyException();
        }
    }

    /// TicketRecord: exit is never null and agrees with rc, on every way in.
    @Test
    void ticketRecord_exitAndRcAgree_onEveryWayIn() {
        var sample = Rec.rec().exited(0).build();
        assertThat(built(rebuilt(sample, "exit", null))).as("null exit").isFalse();
        assertThat(built(rebuilt(sample, "rc", some(3)))).as("exited(0) with rc 3").isFalse();
        assertThat(built(rebuilt(Rec.rec().exited(3).build(), "rc", none()))).as("exited(3) with no rc").isFalse();
    }

    @Test
    void ticketRecord_exitAndRcAgree_onJsonRead() {
        var valid = json(Rec.rec().exited(0).build());
        assertThat(read(valid, TicketRecord.class)).as("control").isEqualTo(Rec.rec().exited(0).build());
        assertThat(read(valid.replace("},\"rc\":0", "},\"rc\":3"), TicketRecord.class)).as("rc 3").isEqualTo("READ-FAILED");
        assertThat(read(valid.replaceAll("\"exit\":\\{[^}]*\\}", "\"exit\":null"), TicketRecord.class)).as("null exit").isEqualTo("READ-FAILED");
    }

    /// Summary: at most 50 failures and 4096 bytes of first error, on every way in.
    @Test
    void summary_isBounded_onEveryWayIn() {
        var sample = Summary.empty();
        var many = new ArrayList<String>();
        for (var i = 0; i < 60; i++) {
            many.add("T#" + i);
        }
        var long4k = "x".repeat(10_000);
        assertThat(built(rebuilt(sample, "failures", many))).as("60 failures").isFalse();
        assertThat(built(rebuilt(sample, "firstError", long4k))).as("10000 bytes").isFalse();
        var valid = json(Summary.summary(List.of("T#1"), "boom"));
        assertThat(read(valid, Summary.class)).as("control").isEqualTo(Summary.summary(List.of("T#1"), "boom"));
        assertThat(read("{\"failures\":" + MAPPER.writeAsString(many).unwrap() + ",\"first_error\":\"boom\"}", Summary.class)).as("60 failures").isEqualTo("READ-FAILED");
        assertThat(read("{\"failures\":[],\"first_error\":\"" + long4k + "\"}", Summary.class)).as("10000 bytes").isEqualTo("READ-FAILED");
    }

    /// Counts: `0 <= failed + skipped <= testcases` per plugin, on every way in (p12).
    @Test
    void pluginCount_isBounded_onEveryWayIn() {
        var sample = Counts.PluginCount.pluginCount(2, 1);
        assertThat(built(Probe.factory(Counts.PluginCount.class, "pluginCount", -5, 0))).as("negative testcases").isFalse();
        assertThat(built(Probe.factory(Counts.PluginCount.class, "pluginCount", 1, 2))).as("failed above testcases").isFalse();
        assertThat(built(Probe.factory(Counts.PluginCount.class, "pluginCount", 1, -1))).as("negative failed").isFalse();
        assertThat(built(Probe.factory(Counts.PluginCount.class, "pluginCount", 2, 1, 2))).as("failed and skipped above testcases").isFalse();
        assertThat(built(Probe.factory(Counts.PluginCount.class, "pluginCount", 2, 0, -1))).as("negative skipped").isFalse();
        assertThat(built(rebuilt(sample, "skipped", 2))).as("canonical skipped above").isFalse();
        assertThat(read("{\"testcases\":1,\"failed\":0,\"skipped\":2}", Counts.PluginCount.class)).as("read skipped above").isEqualTo("READ-FAILED");
        assertThat(built(rebuilt(sample, "testcases", -5))).as("canonical negative").isFalse();
        assertThat(built(rebuilt(sample, "failed", 3))).as("canonical failed above").isFalse();
        assertThat(read(json(sample), Counts.PluginCount.class)).as("control").isEqualTo(sample);
        assertThat(read("{\"testcases\":1,\"failed\":2}", Counts.PluginCount.class)).as("read failed above").isEqualTo("READ-FAILED");
        assertThat(read("{\"testcases\":-5,\"failed\":0}", Counts.PluginCount.class)).as("read negative").isEqualTo("READ-FAILED");
    }

    /// WaitResult: its code is the one the factory computes from the end and the subjects, on every way in (f8e, p5).
    @Test
    void waitResult_codeIsComputed_onEveryWayIn() {
        var sample = WaitResultSample.sample();
        assertThat(built(rebuilt(sample, "code", 0))).as("code 0 for a lost outcome").isFalse();
        var valid = json(sample);
        assertThat(read(valid, WaitResult.class)).as("control").isEqualTo(sample);
        assertThat(read(valid.replace("\"code\":14,\"outcome\"", "\"code\":0,\"outcome\""), WaitResult.class)).as("code 0 for lost").isEqualTo("READ-FAILED");
    }

    /// WaitSubject: its code is the exit code of its outcome, on every way in.
    @Test
    void waitSubject_codeFollowsTheOutcome_onEveryWayIn() {
        var sample = Subjects.terminal("pr:7", WaitOutcome.OK);
        assertThat(built(rebuilt(sample, "code", 14))).as("ok with a lost code").isFalse();
        var valid = json(sample);
        assertThat(read(valid, WaitSubject.class)).as("control").isEqualTo(sample);
        assertThat(read(valid.replace("\"code\":0", "\"code\":14"), WaitSubject.class)).as("ok with code 14").isEqualTo("READ-FAILED");
    }

    @Test
    void ticketId_isCheckedOnTheCanonicalConstructor() {
        assertThat(built(Probe.canonical(TicketId.class, "!!"))).isFalse();
        assertThat(built(Probe.canonical(TicketId.class, (Object) null))).isFalse();
    }

    @Test
    void stopped_signalIsChecked_onTheCanonicalConstructor() {
        assertThat(built(Probe.canonical(Exit.Stopped.class, "sigkill"))).isFalse();
        assertThat(built(Probe.canonical(Exit.Stopped.class, "not a signal"))).isFalse();
    }

    /// Verdict.Running with a cause the reader cannot match must not be buildable (the writer writes only what the reader reads).
    @Test
    void running_causeStaysInsideTheReadersSet() {
        var attempt = Probe.canonical(Verdict.Running.class, "a\nb");
        if (built(attempt)) {
            var verdict = (Verdict) attempt.value();
            assertThat(Verdict.verdict(verdict.text()).unwrap()).isEqualTo(verdict);
        }
    }

    /// A record keeps no alias of a caller's mutable list: a later change to the list the factory was given does not change it.
    @Test
    void summary_doesNotAliasItsInput() {
        var failures = new ArrayList<>(List.of("T#1"));
        var summary = Summary.summary(failures, "boom");
        failures.add("T#2");
        assertThat(summary.failures()).containsExactly("T#1");
    }
}
