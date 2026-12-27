package org.pragmatica.temper.v2.protocol;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;
import org.pragmatica.json.JsonMapper;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.admin.AdminAct;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.record.ArchiveRef;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.FindingsAbsent;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.record.ManifestResult;
import org.pragmatica.temper.v2.protocol.record.MutantOutcome;
import org.pragmatica.temper.v2.protocol.record.MutateBlock;
import org.pragmatica.temper.v2.protocol.record.FailureDetail;
import org.pragmatica.temper.v2.protocol.record.ModuleCount;
import org.pragmatica.temper.v2.protocol.record.Summary;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.ArchiveRef;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.UsualRun;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.MutantDef;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.spec.SpecError;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.FailureKind;
import org.pragmatica.temper.v2.protocol.verdict.StoredVerdict;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.wait.WaitEnd;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;
import org.pragmatica.temper.v2.protocol.wait.WaitResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;

/// Item 2 (checklist): every value a protocol type can hold is written and read back as itself, with no hand list of types:
/// the types are the classes of the package (`ProtocolTypes`), and a wire type with no sample here fails the test, so a type
/// added later cannot be left unchecked. Reads go through the declared type a record field has (a sealed variant is read as
/// its sealed parent), which is the way a controller or an agent reads it.
class ProtocolWireRoundTripTest {
    private static final JsonMapper MAPPER = ProtocolJson.mapper();
    private static final TicketId ID = TicketId.ticketId("t00000000001").unwrap();

    /// Top-level types that never cross the wire, with the reason. Nested types follow their top-level owner.
    static final Map<String, String> NOT_WIRE = Map.ofEntries(Map.entry("CertificatePin", "how a client reaches the controller; it is configuration and never sent"),
                                                                  Map.entry("ControllerLink", "how a client reaches the controller; it is configuration and never sent"),
                                                                  Map.entry("PinnedTrust", "the TLS check of a client; no value"),
                                                                  Map.entry("SpecError", "a refusal's in-process cause; the wire carries RefusalReason"),
                                                                      Map.entry("NoRuleMatches", "an in-process failure of the verdict rules"),
                                                                      Map.entry("DedupKey", "an in-process map key (VR8)"),
                                                                      Map.entry("Selection", "an in-process rendering of Spec's selection"),
                                                                      Map.entry("ExitCodes", "a function table, no value"),
                                                                      Map.entry("CauseTable", "a function table, no value"),
                                                                      Map.entry("BootstrapModules", "the --bootstrap module rule, a function table, no value"),
                                                                      Map.entry("ScriptFile", "the script file rule and its in-process failure (#550)"),
                                                                      Map.entry("VerdictRules", "a function table, no value"),
                                                                      Map.entry("ProtocolJson", "the mapper holder"),
                                                                      Map.entry("Components", "the one non-null check, no value"),
                                                                      Map.entry("Arguments", "the parsed Maven argument model of a spec, in-process"),
                                                                      Map.entry("WireMixins", "the mapper's mixins"),
                                                                      Map.entry("WireName", "the enum contract, no value"),
                                                                      Map.entry("RecordBound", "the upload's size bound and field names, constants with no value"),
                                                                      Map.entry("SealBound", "the preparation bound the controller's backstop adds, a constant with no value"),
                                                                      Map.entry("WorkspaceConfinement", "the refusal text of a file outside the workspace shared by agent and CLI, a constant with no value"));

    private static Spec spec() {
        return Spec.parse(RawSpec.rawSpec("pragmaticalabs/temper", Raw.SHA, "build", List.of("verify"), List.of("FooTest#bar"), List.of(), some(8), 1, false, List.of(), true, "isolated", some(900)),
                          64 * Raw.GIB)
                   .unwrap();
    }

    /// #379: a build with a bootstrap pre-step; the other samples carry none, so the wire shape is round-tripped with and without the field.
    private static Spec bootstrapSpec() {
        return Spec.parse(RawSpec.rawSpec("pragmaticalabs/pragmatica", Raw.SHA, "build", List.of("-pl", "core", "-am", "verify"), List.of(), List.of(), Option.none(), 1, false, List.of(), false, "host", Option.none(),
                                          some(List.of("jbct/jbct-maven-plugin", "jbct/slice-processor"))),
                          64 * Raw.GIB).unwrap();
    }

    private static Spec mutateSpec() {
        return Spec.parse(Raw.mutate(List.of("m1", "m2")), 64 * Raw.GIB).unwrap();
    }

    static Map<Class<?>, List<Object>> samples() {
        var samples = new LinkedHashMap<Class<?>, List<Object>>();
        var at = Rec.T;
        samples.put(Spec.class, List.of(spec(), mutateSpec(), bootstrapSpec()));
        samples.put(MutantDef.class, List.of(MutantDef.mutantDef("m1", "src/A.java", "a + b", "a - b", List.of("ATest", "BTest#m"))));
        samples.put(UsualRun.class, List.of(UsualRun.usualRun(4260, 5400, false), UsualRun.usualRun(5400, 5400, true)));
        samples.put(RawSpec.class, List.of(Raw.build(List.of("verify", "-Dtest=X"))));
        samples.put(TicketRecord.class, List.of(Rec.rec().build(), Rec.rec().exited(3).build(), withSpec(), Rec.rec().findingsAbsent("unreadable: reports.xml is cut off").build()));
        samples.put(ArchiveRef.class, List.of(ArchiveRef.archiveRef("0".repeat(64), 0).unwrap(), ArchiveRef.archiveRef("ab".repeat(32), 2_097_152).unwrap(),
                                                       ArchiveRef.archiveRef("cd".repeat(32), 4096, List.of(ArchiveRef.Cut.cut("log", 7), ArchiveRef.Cut.cut("reports.xml", 1 << 20))).unwrap()));
        samples.put(ArchiveRef.Cut.class, List.of(ArchiveRef.Cut.cut("log", 7), ArchiveRef.Cut.cut("reports.xml", 0)));
        samples.put(FindingsAbsent.class, List.of(FindingsAbsent.noRun(), FindingsAbsent.notProduced(), FindingsAbsent.unreadable("reports.xml is cut off")));
        samples.put(Exit.Exited.class, List.of(Exit.Exited.exited(0), Exit.Exited.exited(137)));
        samples.put(Exit.Oom.class, List.of(Exit.Oom.oom()));
        samples.put(Exit.Timeout.class, List.of(Exit.Timeout.timeout()));
        samples.put(Exit.Stopped.class, List.of(Exit.Stopped.stopped("SIGKILL").unwrap()));
        samples.put(Exit.Refused.class, List.of(Exit.Refused.refused(RefusalReason.RAW_SELECTOR)));
        samples.put(Exit.Lost.class, List.of(Exit.Lost.lost(LostReason.HOST_OOM)));
        samples.put(Summary.class, List.of(Summary.empty(), Summary.summary(List.of("A#b", "C#d"), "boom\nat X"),
                                             Summary.summary(List.of("p.BTest#breaks"), "expected 4 but was 5", List.of(ModuleCount.moduleCount("m-b", "surefire", 2, 1, 0)), List.of(FailureDetail.failureDetail("p.BTest", "breaks", "expected 4 but was 5")))));
        samples.put(ModuleCount.class, List.of(ModuleCount.moduleCount(".", "failsafe", 3, 1, 1)));
        samples.put(FailureDetail.class, List.of(FailureDetail.failureDetail("p.BTest", "", "no method name")));
        samples.put(Counts.class, List.of(Counts.counts(Counts.PluginCount.pluginCount(5, 2, 1), Counts.PluginCount.pluginCount(3, 0, 3))));
        samples.put(Counts.PluginCount.class, List.of(Counts.PluginCount.pluginCount(5, 2, 1)));
        samples.put(ManifestResult.class, List.of(ManifestResult.unspecified(), ManifestResult.manifestResult(Set.of("A", "B"), Set.of("A"))));
        samples.put(WindowDeltas.class, List.of(WindowDeltas.quiet(), windowDeltas()));
        samples.put(WindowDeltas.RootChild.class, List.of(WindowDeltas.RootChild.rootChild("docker.service", 1, 2)));
        samples.put(MutateBlock.class, List.of(MutateBlock.mutateBlock(List.of(MutateBlock.MutantRow.mutantRow("m1", MutantOutcome.RED),
                                                                              MutateBlock.MutantRow.mutantRow("m2", MutantOutcome.SURVIVED)))
                                                          .unwrap()));
        samples.put(MutateBlock.MutantRow.class, List.of(MutateBlock.MutantRow.mutantRow("m1", MutantOutcome.RED)));
        samples.put(UtcInstant.class, List.of(at));
        samples.put(TicketId.class, List.of(ID));
        samples.put(Verdict.Passed.class, List.of(Verdict.Passed.passed()));
        samples.put(Verdict.Undecided.class, List.of(Verdict.Undecided.undecided()));
        samples.put(Verdict.Cancelled.class, List.of(Verdict.Cancelled.cancelled()));
        samples.put(Verdict.Expired.class, List.of(Verdict.Expired.expired()));
        samples.put(Verdict.Empty.class, List.of(Verdict.Empty.empty()));
        samples.put(Verdict.Running.class, List.of(Verdict.Running.running("agent-silent")));
        samples.put(Verdict.Overdue.class, List.of(Verdict.Overdue.overdue()));
        samples.put(Verdict.Refused.class, List.of(Verdict.Refused.refused(RefusalReason.RAW_SELECTOR)));
        samples.put(Verdict.Lost.class, List.of(Verdict.Lost.lost(LostReason.HOST_OOM)));
        samples.put(Verdict.Failed.class, List.of(Verdict.Failed.failed(FailureKind.RC)));
        samples.put(StoredVerdict.class, List.of(StoredVerdict.storedVerdict(Verdict.Passed.passed(), 1)));
        samples.put(AdminAct.class, List.of(AdminAct.adminAct(at, "drain", "host-1", "k", "ours").unwrap()));
        var acceptRow = org.pragmatica.temper.v2.protocol.accept.Accept.accept(7, Raw.SHA, org.pragmatica.temper.v2.protocol.accept.AcceptVerdict.ACCEPT, "rev-1", "s55/r.md", at).unwrap();
        samples.put(org.pragmatica.temper.v2.protocol.accept.Accept.class, List.of(acceptRow));
        samples.put(org.pragmatica.temper.v2.protocol.accept.AcceptPost.class, List.of(org.pragmatica.temper.v2.protocol.accept.AcceptPost.acceptPost(7, Raw.SHA, org.pragmatica.temper.v2.protocol.accept.AcceptVerdict.REJECT, "rev-1", "s55/r.md").unwrap()));
        samples.put(org.pragmatica.temper.v2.protocol.accept.AcceptAnswer.class, List.of(org.pragmatica.temper.v2.protocol.accept.AcceptAnswer.acceptAnswer(org.pragmatica.temper.v2.protocol.accept.AcceptAnswer.Outcome.EXISTS, acceptRow)));
        samples.put(WaitResult.class, List.of(waitResult()));
        samples.put(org.pragmatica.temper.v2.protocol.wait.WaitSubject.class, List.of(Subjects.ticket("t00000000001", WaitOutcome.LOST, Verdict.Lost.lost(LostReason.HOST_OOM)),
                                                                                    Subjects.terminal("pr:7", WaitOutcome.OK)));
        samples.put(PollBody.class, List.of(poll(), poll().withKinds(List.of(JobKind.values())), poll().withMirrors(List.of("pragmaticalabs/temper"))));
        samples.put(PollBody.Partitions.class, List.of(PollBody.Partitions.partitions(1, 2, 3)));
        samples.put(PollBody.Accepted.class, List.of(PollBody.Accepted.accepted(ID, 5)));
        samples.put(PollBody.Refused.class, List.of(PollBody.Refused.refused(ID, "raw-selector")));
        samples.put(PollBody.Sealed.class, List.of(PollBody.Sealed.sealed(ID, "sha256:rec")));
        samples.put(AnswerBody.class, List.of(answer()));
        samples.put(AnswerBody.Offer.class, List.of(AnswerBody.Offer.offer(ID, 6, spec(), 600, at, "sha256:src")));
        samples.put(AnswerBody.Repo.class, List.of(AnswerBody.Repo.repo("acme/tool", "https://github.com/acme/tool.git")));
        samples.put(AnswerBody.DesiredAgent.class, List.of(AnswerBody.DesiredAgent.desiredAgent(Raw.SHA, "sha256:agent")));
        return samples;
    }

    private static TicketRecord withSpec() {
        var record = Rec.rec().build();
        return TicketRecord.ticketRecord(record.id(), some(spec()), "host-1", 4, "agent-1", Rec.T, some(Rec.T), some(Rec.T), some(Rec.T), some(1L << 30),
                                         Exit.Exited.exited(1), some(1), true, WindowKills.OWN, windowDeltas(),
                                         Counts.counts(Counts.PluginCount.pluginCount(5, 2, 1), Counts.PluginCount.pluginCount(3, 0, 3)),
                                         ManifestResult.manifestResult(Set.of("A"), Set.of("A")), Summary.summary(List.of("A#b"), "boom"),
                                         some(MutateBlock.mutateBlock(List.of(MutateBlock.MutantRow.mutantRow("m1", MutantOutcome.RED))).unwrap()),
                                         some(ArchiveRef.archiveRef("ab".repeat(32), 2048).unwrap()), Option.none(), Option.none(), some(2L << 30), some(1L << 30), Option.none(), Option.none(), Option.none())
                           .unwrap();
    }

    private static WindowDeltas windowDeltas() {
        return WindowDeltas.windowDeltas(1, List.of(WindowDeltas.RootChild.rootChild("a.slice", 2, 3)), 4, 5, 6, 7, 8, true, true);
    }

    private static WaitResult waitResult() {
        return WaitResult.waitResult(WaitEnd.ALL_TERMINAL,
                                     List.of(Subjects.ticket("t00000000001", WaitOutcome.LOST, Verdict.Lost.lost(LostReason.HOST_OOM)),
                                             Subjects.terminal("pr:7", WaitOutcome.OK)),
                                     List.of("disk-low"), Subjects.ENDED, Subjects.READ)
                         .unwrap();
    }

    private static PollBody poll() {
        return new PollBody(7, "agent-1", "sha256:terms", 8L << 30, 4L << 30, 3L << 20, 1L << 30, 1L << 20,
                            PollBody.Partitions.partitions(1, 2, 3), List.of(PollBody.Accepted.accepted(ID, 5)), List.of(ID),
                            List.of(PollBody.Refused.refused(ID, "raw-selector")), List.of(ID), List.of(PollBody.Sealed.sealed(ID, "sha256:rec")),
                            List.of("disk-low"));
    }

    private static AnswerBody answer() {
        return new AnswerBody(9, Option.some(2L), List.of(AnswerBody.Offer.offer(ID, 6, spec(), 600, Rec.T, "sha256:src")), List.of(ID), List.of(ID),
                              List.of(ID), List.of(ID), Option.some(1L << 30), Option.some(AnswerBody.DesiredAgent.desiredAgent(Raw.SHA, "sha256:agent")),
                              List.of("alarm"));
    }

    private static String top(Class<?> type) {
        var name = type.getName().substring(type.getName().lastIndexOf('.') + 1);
        var cut = name.indexOf('$');
        return cut < 0 ? name : name.substring(0, cut);
    }

    static boolean isWireValue(Class<?> type) {
        var simple = type.getName().substring(type.getName().lastIndexOf('.') + 1);
        // MutateStatus is derived from the rows by `completeness`, never written or read.
        return !type.isInterface() && !type.isEnum() && !NOT_WIRE.containsKey(top(type)) && !simple.contains("$MutateStatus");
    }

    /// The type a field of that type is read as: a sealed variant is read as its sealed parent.
    static Class<?> declared(Class<?> type) {
        var owner = type.getEnclosingClass();
        return owner != null && owner.isSealed() ? owner : type;
    }

    @Test
    void everyWireTypeOfThePackage_hasASample() {
        var samples = samples();
        // control: the enumeration found the package (an empty list would pass the check below for nothing)
        assertThat(ProtocolTypes.all()).contains(Spec.class, TicketRecord.class, Exit.Oom.class, WaitResult.class, PollBody.Sealed.class, Verdict.Passed.class);
        var missing = new TreeSet<String>();
        for (var type : ProtocolTypes.all()) {
            if (isWireValue(type) && !samples.containsKey(type)) {
                missing.add(type.getName());
            }
        }
        assertThat(missing).as("%s", ProtocolTypes.addSampleFor(missing, "ProtocolWireRoundTripTest.samples")).isEmpty();
    }

    @Test
    void everySample_isOfAPackageType() {
        var known = new TreeSet<String>();
        ProtocolTypes.all().forEach(type -> known.add(type.getName()));
        var stale = new ArrayList<String>();
        samples().keySet().forEach(type -> {
            if (!known.contains(type.getName())) {
                stale.add(type.getName());
            }
        });
        assertThat(stale).isEmpty();
    }

    @Test
    void everySample_isWrittenAndReadBackAsItself() {
        var failures = new ArrayList<String>();
        samples().forEach((type, values) -> values.forEach(value -> {
            var json = MAPPER.writeAsString(value).fold(cause -> "WRITE-FAILED " + cause.message(), text -> text);
            if (json.startsWith("WRITE-FAILED")) {
                failures.add(type.getSimpleName() + ": " + json);
                return;
            }
            var read = MAPPER.readString(json, declared(type)).fold(cause -> (Object) ("READ-FAILED " + cause.message()), found -> found);
            if (!value.equals(read)) {
                failures.add(type.getName() + " " + json + " read as " + read);
            }
        }));
        assertThat(failures).as("samples that do not survive write then read").isEmpty();
    }

    @Test
    void everyEnumConstant_isWrittenAndReadBackAsItself() {
        var failures = new ArrayList<String>();
        for (var type : ProtocolTypes.all()) {
            if (!type.isEnum() || NOT_WIRE.containsKey(top(type))) {
                continue;
            }
            for (var constant : type.getEnumConstants()) {
                var json = MAPPER.writeAsString(constant).fold(cause -> "WRITE-FAILED", text -> text);
                var read = MAPPER.readString(json, type).fold(cause -> (Object) ("READ-FAILED " + cause.message()), found -> found);
                if (!constant.equals(read)) {
                    failures.add(type.getSimpleName() + "." + constant + " " + json + " read as " + read);
                }
            }
        }
        assertThat(failures).isEmpty();
    }

    /// H1 in one line: each exit, inside a record, sealed and read back with the same exit and the same rc.
    @Test
    void aTicketRecord_ofEveryExit_isWrittenAndReadBackAsItself() {
        var exits = List.<Exit>of(Exit.Exited.exited(0), Exit.Oom.oom(), Exit.Timeout.timeout(), Exit.Stopped.stopped("SIGTERM").unwrap(),
                                  Exit.Refused.refused(RefusalReason.RAW_SELECTOR), Exit.Lost.lost(LostReason.HOST_OOM));
        var failures = new ArrayList<String>();
        for (var exit : exits) {
            var rec = exit instanceof Exit.Exited ? Rec.rec().exit(exit) : Rec.rec().exit(exit).rc(none());
            var record = rec.build();
            var json = MAPPER.writeAsString(record).unwrap();
            var read = MAPPER.readString(json, TicketRecord.class).fold(cause -> (Object) ("READ-FAILED " + cause.message()), found -> found);
            if (!record.equals(read)) {
                failures.add(exit + " " + json + " read as " + read);
            }
        }
        assertThat(failures).isEmpty();
    }

    /// Two exits that differ must write differently: Oom and Timeout both write `{}` today (H1).
    @Test
    void distinctExits_writeDistinctJson() {
        var written = new TreeSet<String>();
        List.<Exit>of(Exit.Oom.oom(), Exit.Timeout.timeout()).forEach(exit -> written.add(MAPPER.writeAsString(exit).unwrap()));
        assertThat(written).hasSize(2);
    }
}
