package org.pragmatica.temper.v2.protocol;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.record.MutantOutcome;
import org.pragmatica.temper.v2.protocol.record.MutateBlock;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Option.none;

/// A3 L1: the version of the rule table is tied to what the table says. A rule is a function, so the table cannot be fingerprinted by reading it;
/// this test fingerprints what it DECIDES: every record of a fixed corpus (every kind of exit, window, cancel, findings shape, findings
/// absence and spec) is put through `VerdictRules.firstMatch`, and the lines `<n>: rule:verdict` are hashed with SHA-256. A change of what any rule
/// says about any record of the corpus changes the digest and fails this test until `VERDICT_RULES_VERSION` is bumped and the new digest pinned under the
/// new version: a verdict stored at version N can then never be read as one the table of version N+1 would have given. The pins of earlier versions are
/// history, kept so a re-pin under the same number shows in review. Changing the corpus changes the digest too: it is part of what is pinned.
class VerdictRulesDigestTest {
    private static final Map<Integer, String> PINNED = Map.of(2,
                                                         "5d6428eb240ed520ba613fd589e4ef2b18340839e3a7de8756be8cd959d815fb",
                                                         3,
                                                         "f7f387c4a9196d25b6dc020a87dac9b920062ab2d6e84d5532616e4c0aed280a",
                                                         4,
                                                         "fa83ce03d9afe7b587df2c2ec688b1c93cf12305f8803a51f38b3742e71cf219",
                                                         5,
                                                         "d81a160641214363adf06c4373b307d6214e4df1fe2c670f445d13314297146c",
                                                         6,
                                                         "9c1196621eb022ea4b96af61242694f3e9afd9533900921d599209ccfe7441a5",
                                                         7,
                                                         "326dd056935d14f6f5226591bc1f727be1c9b67b739b61f74aad2077e0764d37",
                                                         8,
                                                         "289475c152c88604f09175b8d4b1d5db2faa6a8d48a90aaf045c758555d595c3",
                                                         9,
                                                         "c7eda12824787f0812636c16c31d6a51435c7f6841f7a23f92989961b3d7ecdb",
                                                         10,
                                                         "01bb312d491393110f4a1a30e08399d425903deee5cb47666b3761e5322babbd",
                                                         11,
                                                         "d68d202ceea3d252b46fb715e2ebc617e4363f769ba2d2e1c60cd26741f8999c");

    @Test
    void theRuleTable_decidesTheCorpusAsItsVersionPinned() {
        var digest = digest(corpus());

        assertThat(PINNED).as("no digest is pinned for the version " + VerdictRules.VERDICT_RULES_VERSION + "; the table's digest is " + digest)
                          .containsKey(VerdictRules.VERDICT_RULES_VERSION);
        assertThat(digest).as("the rules decide the corpus differently from version " + VerdictRules.VERDICT_RULES_VERSION
                              + ": bump VERDICT_RULES_VERSION and pin this digest under the new version")
                          .isEqualTo(PINNED.get(VerdictRules.VERDICT_RULES_VERSION));
    }

    @Test
    void theCorpus_reachesEveryRuleAndNoRecordMatchesNone() {
        var lines = lines(corpus());

        for (var number : VerdictRules.RULES.stream().map(VerdictRules.Rule::number).toList()) {
            assertThat(lines.stream().filter(line -> line.contains(": " + number + ":")).count()).as("records decided by rule " + number).isPositive();
        }
        assertThat(lines).as("a record no rule matches").noneMatch(line -> line.contains(": none"));
    }

    private static List<String> lines(List<TicketRecord> corpus) {
        var lines = new ArrayList<String>();

        for (var record : corpus) {
            lines.add(lines.size() + ": " + VerdictRules.firstMatch(record).map(match -> match.rule() + ":" + match.verdict().text()).or("none"));
        }
        return lines;
    }

    private static String digest(List<TicketRecord> corpus) {
        try {
            var sha = MessageDigest.getInstance("SHA-256");

            return HexFormat.of().formatHex(sha.digest(String.join("\n", lines(corpus)).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<TicketRecord> corpus() {
        var records = new ArrayList<TicketRecord>();

        for (var exit : exits()) {
            for (var window : List.of(WindowKills.NONE, WindowKills.OWN, WindowKills.OTHER, WindowKills.HOST_OOM, WindowKills.UNREADABLE)) {
                for (var cancel : List.of(false, true)) {
                    for (var shape : Shape.values()) {
                        for (var absent : List.<Option<String>>of(none(), Option.some("not produced"), Option.some("not expected"))) {
                            for (var spec : specs()) {
                                records.add(record(exit, window, cancel, shape, absent, spec));
                            }
                        }
                    }
                }
            }
        }
        records.addAll(controlRedRecords());
        records.addAll(ownKillRecords());
        records.addAll(skippedRecords());
        records.addAll(jvmOomRecords());
        records.addAll(noOutputRecords());
        return records;
    }

    /// temper#596 (version 11): a job its watcher ended (a non-zero exit whose cause leads with `no-output`), alone, with a failed testcase, with an own OOM kill, with the cancel flag, of a mutate, and with a later reason; the same cause under exit 0; and the same for `no-output-in-tests`, a hang that may be a test's.
    private static List<TicketRecord> noOutputRecords() {
        return List.of(Rec.rec().exited(10).cause("no-output").build(),
                       Rec.rec().exited(10).cause("no-output; window unreadable: x").testcases(40, 3).build(),
                       Rec.rec().exited(10).cause("no-output").window(WindowKills.OWN).ownOomKill(1).build(),
                       Rec.rec().exited(10).cause("no-output").window(WindowKills.HOST_OOM).build(),
                       Rec.rec().exited(10).cause("no-output").cancel(true).build(),
                       Rec.rec().spec(Specs.mutate()).exited(10).cause("no-output").build(),
                       Rec.rec().exited(10).build(),
                       Rec.rec().exited(0).cause("no-output").build(),
                       Rec.rec().exited(10).cause("no-output-in-tests").build(),
                       Rec.rec().exited(10).cause("no-output-in-tests; window unreadable: x").testcases(40, 3).build(),
                       Rec.rec().exited(10).cause("no-output-in-tests").window(WindowKills.OWN).ownOomKill(1).build(),
                       Rec.rec().exited(10).cause("no-output-in-tests").window(WindowKills.HOST_OOM).build(),
                       Rec.rec().exited(0).cause("no-output-in-tests").build());
    }

    /// L2 (version 4): a mutate unit that exited 16 (control-red) or 12 (a job refused before the control), with no kill verdict recorded (rule 7 reads
    /// `FAILED(control-red)` and `REFUSED(preflight-undecided)`), and the same exits with a kill row, with no block, and of a build unit (`FAILED(rc)`), so a change of that decision moves the digest.
    private static List<TicketRecord> controlRedRecords() {
        var noRows = MutateBlock.mutateBlock(List.of()).unwrap();
        var oneKill = MutateBlock.mutateBlock(List.of(MutateBlock.MutantRow.mutantRow("m1", MutantOutcome.RED))).unwrap();

        return List.of(Rec.rec().spec(Specs.mutate()).exited(16).mutate(noRows).build(),
                       Rec.rec().spec(Specs.mutate()).exited(16).mutate(oneKill).build(),
                       Rec.rec().spec(Specs.mutate()).exited(16).build(),
                       Rec.rec().spec(Specs.mutate()).exited(12).mutate(noRows).build(),
                       Rec.rec().spec(Specs.mutate()).exited(12).mutate(oneKill).build(),
                       Rec.rec().spec(Specs.mutate()).exited(12).build(),
                       Rec.rec().spec(Specs.buildVerify()).exited(12).build(),
                       Rec.rec().spec(Specs.buildVerify()).exited(16).build());
    }

    /// C-436-1 (version 6): a unit that exited non-zero with an own OOM kill, of a build and of a mutate control, with and without testcases and
    /// without the kill, and the same kill in a window that is not the run's own, so a change of that decision moves the digest.
    private static List<TicketRecord> ownKillRecords() {
        var noRows = MutateBlock.mutateBlock(List.of()).unwrap();

        return List.of(Rec.rec().exited(1).window(WindowKills.OWN).ownOomKill(1).testcases(0, 0).build(),
                       Rec.rec().exited(1).window(WindowKills.OWN).ownOomKill(1).testcases(40, 3).build(),
                       Rec.rec().exited(1).window(WindowKills.OWN).ownOomKill(0).testcases(40, 3).build(),
                       Rec.rec().exited(1).window(WindowKills.HOST_OOM).ownOomKill(1).testcases(40, 3).build(),
                       Rec.rec().spec(Specs.mutate()).exited(16).window(WindowKills.OWN).ownOomKill(1).testcases(0, 0).mutate(noRows).build(),
                       Rec.rec().spec(Specs.mutate()).exited(16).window(WindowKills.OWN).ownOomKill(0).testcases(0, 0).mutate(noRows).build(),
                       Rec.rec().spec(Specs.buildVerify()).window(WindowKills.OWN).ownOomKill(1).testcases(40, 0).build(),
                       Rec.rec().spec(Specs.mutate()).window(WindowKills.OWN).ownOomKill(1).testcases(40, 3).build(),
                       Rec.rec().spec(Specs.execVerify()).window(WindowKills.OWN).ownOomKill(1).testcases(40, 0).build(),
                       Rec.rec().spec(Specs.buildVerify()).window(WindowKills.OTHER).ownOomKill(1).testcases(40, 0).build(),
                       Rec.rec().spec(Specs.buildVerify()).window(WindowKills.HOST_OOM).ownOomKill(1).testcases(40, 0).build(),
                       Rec.rec().spec(Specs.mutate()).window(WindowKills.UNREADABLE).ownOomKill(1).testcases(40, 0).build(),
                       Rec.rec().spec(Specs.buildVerify()).window(WindowKills.HOST_OOM).ownOomKill(0).testcases(40, 0).build());
    }

    /// Version 7 (#414): a selection whose testcases all skipped themselves is `EMPTY` (rule 5), one with a testcase that ran stays `PASSED`, and the same
    /// all-skipped selection on a non-zero exit is `FAILED(rc)`, an `exited(0)` whose cause leads with `docker-unavailable` is `LOST(docker-unavailable)` and one that exited 1 keeps its verdict, so a change of that decision moves the digest.
    private static List<TicketRecord> skippedRecords() {
        var expected = Set.of("A");

        return List.of(Rec.rec().skipped(3, 3).manifest(expected, expected).build(),
                       Rec.rec().skipped(3, 2).manifest(expected, expected).build(),
                       Rec.rec().skipped(3, 3).manifest(expected, expected).exited(1).build(),
                       Rec.rec().skipped(3, 3).build(),
                       Rec.rec().cause("docker-unavailable; unable to start unit").build(),
                       Rec.rec().cause("docker-unavailable").exited(1).build(),
                       Rec.rec().cause("bootstrap; docker-unavailable").build(),
                       Rec.rec().cause("docker-probe-infra; Unable to find image").build(),
                       Rec.rec().cause("docker-probe-infra").exited(1).build());
    }

    /// #484 (version 8): a unit whose cause leads with `oom-jvm`, of a build (exit 6, exit 9 and exit 1, with and without failed testcases) and of a mutate control (exit 16), under a zero exit, with an own kill, in a window that is not the run's own, and with a
    /// cause that only mentions the word, so a change of that decision moves the digest.
    private static List<TicketRecord> jvmOomRecords() {
        var noRows = MutateBlock.mutateBlock(List.of()).unwrap();
        var signal = "oom-jvm; a JVM ran out of memory";

        return List.of(Rec.rec().exited(6).testcases(0, 0).cause(signal).build(),
                       Rec.rec().exited(6).testcases(40, 3).cause(signal).build(),
                       Rec.rec().exited(9).testcases(40, 0).cause(signal).build(),
                       Rec.rec().exited(1).testcases(40, 3).cause("oom-jvm").build(),
                       Rec.rec().exited(0).cause(signal).build(),
                       Rec.rec().exited(6).window(WindowKills.OWN).ownOomKill(1).cause(signal).build(),
                       Rec.rec().exited(6).window(WindowKills.OTHER).cause(signal).build(),
                       Rec.rec().exited(6).cause("deps-unresolved; oom-jvm").build(),
                       Rec.rec().spec(Specs.mutate()).exited(16).testcases(0, 0).mutate(noRows).cause(signal).build(),
                       Rec.rec().spec(Specs.mutate()).exited(16).testcases(0, 0).mutate(noRows).cause("none").build());
    }

    private enum Shape {
        ONE_GREEN,
        ONE_FAILED,
        NONE_RUN_MANIFEST_EXPECTED,
        ONE_GREEN_CLASS_MISSING
    }

    private static List<Exit> exits() {
        return List.of(Exit.Exited.exited(0),
                       Exit.Exited.exited(1),
                       Exit.Refused.refused(RefusalReason.RAW_SELECTOR),
                       Exit.Oom.oom(),
                       Exit.Timeout.timeout(),
                       Exit.Stopped.stopped("SIGKILL").unwrap(),
                       Exit.Lost.lost(LostReason.UNIT_VANISHED));
    }

    private static List<Option<Spec>> specs() {
        return List.of(none(),
                       Option.some(Specs.execCompile()),
                       Option.some(Specs.execVerify()),
                       Option.some(Specs.buildVerify()),
                       Option.some(Specs.buildCompile()),
                       Option.some(Specs.mutate()));
    }

    private static TicketRecord record(Exit exit, WindowKills window, boolean cancel, Shape shape, Option<String> absent, Option<Spec> spec) {
        var base = Rec.rec().exit(exit).window(window).cancel(cancel);
        var shaped = shaped(withRc(base, exit), shape);
        var withAbsence = absent.fold(() -> shaped, shaped::findingsAbsent);

        return spec.fold(() -> withAbsence, withAbsence::spec).build();
    }

    private static Rec withRc(Rec rec, Exit exit) {
        return exit instanceof Exit.Exited exited
               ? rec.exited(exited.rc())
               : rec.rc(none());
    }

    private static Rec shaped(Rec rec, Shape shape) {
        return switch (shape) {
            case ONE_GREEN -> rec;
            case ONE_FAILED -> rec.testcases(1, 1);
            case NONE_RUN_MANIFEST_EXPECTED -> rec.testcases(0, 0).manifest(Set.of("ATest"), Set.of());
            case ONE_GREEN_CLASS_MISSING -> rec.manifest(Set.of("ATest"), Set.of());
        };
    }
}
