package org.pragmatica.temper.dist.gate;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// S0 G3: the lint of the gate's data files (design-v2-r13 §13.4.2, §13.4.7). The real files are clean; every mutation below is a
/// copy of a real file with one thing broken, and each must turn the lint red with the reason named. A mutation that does not apply
/// (its anchor absent from the file) fails the test, so a mutant never passes by touching nothing.
class RowsLintTest {
    static final String ROWS = GateData.read("host-gates.rows");
    static final String ENTRY = GateData.read("entry-points.rows");
    static final String STAGE_ROWS = GateData.stageRows();

    // ---- the real files ----
    @Test
    void hostGatesRows_isClean() {
        assertThat(RowsLint.rows(ROWS)).isEmpty();
    }

    @Test
    void entryPointsRows_isClean() {
        assertThat(RowsLint.entryPoints(ENTRY)).isEmpty();
    }

    @Test
    void everyRowAStageNames_exists_andEveryRowIsNamed() {
        assertThat(RowsLint.stageRows(ROWS, STAGE_ROWS)).isEmpty();
    }

    @Test
    void thePlaceholderSet_isTheThree_inBothFiles() {
        assertThat(RowsLint.placeholders(ROWS)).isEmpty();
        assertThat(RowsLint.placeholders(ENTRY)).isEmpty();
    }

    // ---- mutations: a stage-named row deleted ----
    @Test
    void aStageNamedRow_deleted_turnsTheLintRed() {
        var gone = without(ROWS, "C1");

        assertThat(RowsLint.stageRows(gone, STAGE_ROWS)).anyMatch(e -> e.contains("names row C1"));
    }

    @Test
    void aRowNoStageNames_turnsTheLintRed() {
        var extra = ROWS + "\n" + block(ROWS, "C8").replace("id: C8", "id: C8-orphan") + "\n";

        assertThat(RowsLint.stageRows(extra, STAGE_ROWS)).anyMatch(e -> e.contains("C8-orphan is named by no stage"));
    }

    // ---- mutations: one field corrupted ----
    @Test
    void anUnknownKind_isRed() {
        assertThat(RowsLint.rows(mutate(ROWS, "\nkind: confined\n", "\nkind: confinded\n"))).anyMatch(e -> e.contains("kind 'confinded'"));
    }

    @Test
    void anUnknownSys_isRed() {
        assertThat(RowsLint.rows(mutate(ROWS, "sys: -", "sys: maybe"))).anyMatch(e -> e.contains("sys 'maybe'"));
    }

    @Test
    void anUnknownHost_isRed() {
        assertThat(RowsLint.rows(mutate(ROWS, "hosts: cloudbb-10", "hosts: cloudbb-11"))).anyMatch(e -> e.contains("hosts 'cloudbb-11'"));
    }

    @Test
    void anEmptyHostList_isRed() {
        assertThat(RowsLint.rows(mutate(ROWS, "hosts: cloudbb-10", "hosts: "))).anyMatch(e -> e.contains("is not a list of"));
    }

    @Test
    void aMissingRequiredKey_isRed() {
        assertThat(RowsLint.rows(mutate(ROWS,
                                        "enforcer: the kernel's cap scope; `Q` (landed by `seed-host` before any check, RP-8)\n",
                                        ""))).anyMatch(e -> e.contains("C1: missing enforcer"));
    }

    @Test
    void aRowWithNoAct_isRed() {
        assertThat(RowsLint.rows(mutate(ROWS,
                                        "act: confined the unit's `RuntimeMaxSec` end; the stand-in loop ended by handle | boundary: own user manager; kill(2) uid match\n",
                                        ""))).anyMatch(e -> e.contains("C8: missing act"));
    }

    @Test
    void anUnknownKey_isRed() {
        assertThat(RowsLint.rows(mutate(ROWS, "reach: the test unit\n", "reach: the test unit\nreachh: x\n"))).anyMatch(e -> e.contains("unknown key 'reachh'"));
    }

    @Test
    void aDerivedKey_isRed() {
        assertThat(RowsLint.rows(mutate(ROWS, "reach: the test unit\n", "reach: the test unit\nuses: S0:C1.sh\n"))).anyMatch(e -> e.contains("key 'uses' is derived"));
    }

    @Test
    void aDuplicateKey_isRed() {
        assertThat(RowsLint.rows(mutate(ROWS, "reach: the test unit\n", "reach: the test unit\nreach: again\n"))).anyMatch(e -> e.contains("duplicate key 'reach'"));
    }

    @Test
    void aDuplicateId_isRed() {
        assertThat(RowsLint.rows(mutate(ROWS, "id: C8", "id: C1"))).anyMatch(e -> e.contains("C1: duplicate id"));
    }

    @Test
    void aKillCapableRowWithoutPrecondition_isRed() {
        assertThat(RowsLint.rows(mutate(ROWS, "pre: headroom", "pre: -"))).anyMatch(e -> e.contains("kill-capable row without a precondition"));
    }

    @Test
    void aReachingRowWithoutN_isRed() {
        var reaching = ROWS.lines()
                           .filter(l -> l.startsWith("pre: "))
                           .filter(l -> l.contains("N(a)"))
                           .findFirst()
                           .orElseThrow();

        assertThat(RowsLint.rows(mutate(ROWS, reaching, "pre: headroom"))).anyMatch(e -> e.contains("reaching row without N(a)"));
    }

    @Test
    void aReachingRowThatKeepsNoStanding_isRed() {
        var reaching = ROWS.lines()
                           .filter(l -> l.startsWith("pre: "))
                           .filter(l -> l.contains("N(a)"))
                           .findFirst()
                           .orElseThrow();

        assertThat(RowsLint.rows(mutate(ROWS, reaching, "pre: N(a) only"))).anyMatch(e -> e.contains("does not subtract Standing(h)"));
    }

    @Test
    void aSystemDaemonActWithoutGate_isRed() {
        assertThat(RowsLint.rows(mutate(ROWS, "sys: -", "sys: act"))).anyMatch(e -> e.contains("a system-daemon act with no gate act"));
    }

    // ---- mutations: the act and its argv template ----
    @Test
    void anUnknownActMode_isRed() {
        assertThat(RowsLint.rows(mutate(ROWS, "act: confined the unit's", "act: free the unit's"))).anyMatch(e -> e.contains("act mode 'free'"));
    }

    @Test
    void aGateActWithoutTarget_isRed() {
        assertThat(RowsLint.rows(mutate(ROWS,
                                        "act: gate /usr/bin/systemctl reboot | target: the host",
                                        "act: gate /usr/bin/systemctl reboot"))).anyMatch(e -> e.contains("gate act without a target predicate"));
    }

    @Test
    void aConfinedActWithoutBoundary_isRed() {
        assertThat(RowsLint.rows(mutate(ROWS, "| boundary: own user manager; kill(2) uid match", ""))).anyMatch(e -> e.contains("confined act without a boundary"));
    }

    @Test
    void aRelativeProgram_isRed() {
        assertThat(RowsLint.rows(mutate(ROWS, "act: gate /usr/bin/systemctl reboot", "act: gate systemctl reboot"))).anyMatch(e -> e.contains("is not a literal absolute path or a builtin"));
    }

    @Test
    void aHoleInProgramPosition_isRed() {
        assertThat(RowsLint.rows(mutate(ROWS, "act: gate /usr/bin/systemctl reboot", "act: gate {cid} reboot"))).anyMatch(e -> e.contains("a hole in the program position"));
    }

    @Test
    void anUnknownHoleType_isRed() {
        assertThat(RowsLint.rows(mutateAct(ROWS, "{cid}", "{cidx}"))).anyMatch(e -> e.contains("unknown hole type 'cidx'"));
    }

    @Test
    void aMalformedHole_isRed() {
        assertThat(RowsLint.rows(mutateAct(ROWS, "{cid}", "{cid"))).anyMatch(e -> e.contains("malformed hole token"));
    }

    @Test
    void aUnitHoleWithoutNames_isRed() {
        assertThat(RowsLint.rows(mutate(ROWS, "{unit:user@<T>.service}", "{unit}"))).anyMatch(e -> e.contains("unknown hole type 'unit'") || e.contains("unit hole without names"));
    }

    @Test
    void aShellCharacterInAToken_isRed() {
        assertThat(RowsLint.rows(mutate(ROWS,
                                        "act: gate /usr/bin/systemctl reboot",
                                        "act: gate /usr/bin/systemctl reboot;rm"))).anyMatch(e -> e.contains("carries a pattern or shell character"));
    }

    @Test
    void aBytesHoleWithoutBound_isRed() {
        var bound = ROWS.lines().filter(l -> l.startsWith("bound: ")).findFirst().orElseThrow();

        assertThat(RowsLint.rows(mutate(ROWS, bound + "\n", ""))).anyMatch(e -> e.contains("a {bytes} hole with no row-declared bound"));
    }

    // ---- mutations: a fourth placeholder ----
    @Test
    void aFourthPlaceholderInATemplate_isRed() {
        var four = mutate(ROWS, "act: gate /usr/bin/systemctl reboot", "act: gate /usr/bin/systemctl reboot --uid=<X>");

        assertThat(RowsLint.rows(four)).anyMatch(e -> e.contains("placeholder <X> is not one of <T>, <A>, <D>"));
    }

    @Test
    void aFourthPlaceholderInProse_isRed() {
        assertThat(RowsLint.placeholders(mutate(ROWS, "reach: the test unit", "reach: the test unit <Z>"))).anyMatch(e -> e.contains("placeholder <Z>"));
    }

    @Test
    void aLostPlaceholder_isRed() {
        assertThat(RowsLint.placeholders(ROWS.replace("<A>", "A").replace("<D>", "D").replace("<T>", "T"))).anyMatch(e -> e.contains("want all of"));
    }

    @Test
    void aFourthPlaceholderInEntryPoints_isRed() {
        assertThat(RowsLint.entryPoints(mutate(ENTRY, "<T>", "<Q>"))).anyMatch(e -> e.contains("placeholder <Q>"));
    }

    // ---- mutations: entry-points.rows ----
    @Test
    void aMapLineWithTwoFields_isRed() {
        assertThat(RowsLint.entryPoints(mutate(ENTRY,
                                               "map: bigboy | bigboy-aether aether | bigboy-temper temper",
                                               "map: bigboy | bigboy-aether aether"))).anyMatch(e -> e.contains("map wants"));
    }

    @Test
    void aMissingMapBlock_isRed() {
        assertThat(RowsLint.entryPoints(mutate(ENTRY,
                                               "map: cloudbb-9 | cloudbb-9 aether | cloudbb-9-temper temper\n",
                                               ""))).anyMatch(e -> e.contains("are not the first-act hosts"));
    }

    @Test
    void aFirstActWithFourFields_isRed() {
        assertThat(RowsLint.entryPoints(mutate(ENTRY, "first-act: bigboy | S3A | 1 | ", "first-act: bigboy | S3A | "))).anyMatch(e -> e.contains("first-act wants 5 fields"));
    }

    @Test
    void anUnknownFirstActStage_isRed() {
        assertThat(RowsLint.entryPoints(mutate(ENTRY, "first-act: bigboy | S3A", "first-act: bigboy | S9"))).anyMatch(e -> e.contains("unknown stage 'S9'"));
    }

    @Test
    void anEntryPointBeforeTheFirstAct_isRed() {
        assertThat(RowsLint.entryPoints(mutate(ENTRY,
                                               "hosts: cloudbb-10 from S0; bigboy from S3A; cloudbb-9 from S8\nsteps: yes\ngate: yes\nfence: uid `temper`'s groups",
                                               "hosts: cloudbb-10 from S0; bigboy from S0; cloudbb-9 from S8\nsteps: yes\ngate: yes\nfence: uid `temper`'s groups"))).anyMatch(e -> e.contains("before the host's first act"));
    }

    @Test
    void anEntryPointOnAnUnknownHost_isRed() {
        assertThat(RowsLint.entryPoints(mutate(ENTRY,
                                               "hosts: bigboy from S3A\nsteps: no",
                                               "hosts: bigboy2 from S3A\nsteps: no"))).anyMatch(e -> e.contains("is not '<host> from <stage>'"));
    }

    @Test
    void aGateEntryThatRunsNoStep_isRed() {
        assertThat(RowsLint.entryPoints(mutate(ENTRY, "steps: no\ngate: no", "steps: no\ngate: yes"))).anyMatch(e -> e.contains("gate yes but runs no step"));
    }

    @Test
    void anEntryFlagNotYesNo_isRed() {
        assertThat(RowsLint.entryPoints(mutate(ENTRY, "steps: no\ngate: no", "steps: maybe\ngate: no"))).anyMatch(e -> e.contains("steps 'maybe' is not yes|no"));
    }

    @Test
    void anEntryMissingAKey_isRed() {
        assertThat(RowsLint.entryPoints(mutate(ENTRY, "read: D1, D7 and D12 at each boundary\n", ""))).anyMatch(e -> e.contains("entry temper-login: missing read"));
    }

    @Test
    void aDuplicateEntry_isRed() {
        assertThat(RowsLint.entryPoints(mutate(ENTRY, "id: temper-manager", "id: temper-login"))).anyMatch(e -> e.contains("entry temper-login: duplicate id"));
    }

    @Test
    void aMissingFirstActHost_isRed() {
        assertThat(RowsLint.entryPoints(ENTRY.lines()
                                             .filter(l -> !l.startsWith("first-act: bigboy"))
                                             .collect(Collectors.joining("\n")))).anyMatch(e -> e.contains("first-act hosts"));
    }

    // ---- stage-rows.txt itself ----
    @Test
    void aMalformedStageRowsLine_isRed() {
        assertThat(RowsLint.stageRows(ROWS, STAGE_ROWS + "S0\n")).anyMatch(e -> e.contains("is not '<stage> <row>'"));
    }

    @Test
    void anUnknownStageInStageRows_isRed() {
        assertThat(RowsLint.stageRows(ROWS, STAGE_ROWS + "S9 C1\n")).anyMatch(e -> e.contains("is not '<stage> <row>'"));
    }

    @Test
    void aReachingRowWithNoGateAct_isRed() {
        var reaching = ROWS.lines().filter(l -> l.startsWith("pre: ") && l.contains("N(a)")).findFirst().orElseThrow();
        var at = ROWS.indexOf(reaching);
        var end = ROWS.indexOf("\n\n", at);
        var body = ROWS.substring(at, end);
        var confined = body.lines()
                           .map(l -> l.startsWith("act: gate ")
                                     ? "act: confined x | boundary: y"
                                     : l)
                           .collect(Collectors.joining("\n"));

        assertThat(RowsLint.rows(ROWS.substring(0, at) + confined + ROWS.substring(end))).anyMatch(e -> e.contains("reaching row with no gate act"));
    }

    @Test
    void anIdThatIsNotARowId_isRed() {
        assertThat(RowsLint.rows(mutate(ROWS, "\nid: C8\n", "\nid: C8 x\n"))).anyMatch(e -> e.contains("id is not a row id"));
    }

    @Test
    void anEmptyGateTemplate_isRed() {
        assertThat(RowsLint.rows(mutate(ROWS, "act: gate /usr/bin/systemctl reboot | target:", "act: gate  | target:"))).anyMatch(e -> e.contains("empty gate template"));
    }

    @Test
    void aFileWithNoRows_isRed() {
        assertThat(RowsLint.rows("# only a comment\n")).anyMatch(e -> e.equals("no rows"));
    }

    @Test
    void theSignalBuiltin_isAProgram() {
        assertThat(RowsLint.rows(mutate(ROWS, "act: gate /usr/bin/systemctl reboot", "act: gate @signal reboot"))).noneMatch(e -> e.contains("not a literal absolute path"));
    }

    // ---- F1: a token that holds a hole admits only what a substitution can produce ----
    @Test
    void aGlobAfterAPlaceholder_isRed() {
        assertThat(RowsLint.rows(mutate(ROWS,
                                        "act: gate /usr/bin/systemctl reboot",
                                        "act: gate /usr/bin/systemctl reboot /home/<A>/*"))).anyMatch(e -> e.contains("carries a pattern or shell character"));
    }

    @Test
    void aGlobInAUnitName_isRed() {
        assertThat(RowsLint.rows(mutate(ROWS, "{unit:user@<T>.service}", "{unit:a*}"))).anyMatch(e -> e.contains("carries a pattern or shell character"));
        assertThat(RowsLint.rows(mutate(ROWS, "{unit:user@<T>.service}", "{unit:temper-*}"))).anyMatch(e -> e.contains("carries a pattern or shell character"));
        assertThat(RowsLint.rows(mutate(ROWS, "{unit:user@<T>.service}", "{unit:a[bc]}"))).anyMatch(e -> e.contains("carries a pattern or shell character"));
    }

    @Test
    void aCharacterNoSubstitutionProduces_inARowNotOnTheList_isRed() {
        assertThat(RowsLint.rows(mutate(ROWS,
                                        "act: gate /usr/bin/systemctl reboot",
                                        "act: gate /usr/bin/systemctl reboot x@<T>"))).anyMatch(e -> e.contains("a substitution cannot produce"));
    }

    @Test
    void anEmptyUnitName_isRed() {
        assertThat(RowsLint.rows(mutate(ROWS, "{unit:user@<T>.service}", "{unit:a.service|}"))).anyMatch(e -> e.contains("empty name"));
    }

    @Test
    void theExemptionTable_isExactlyTheRowsThatNeedIt() {
        var red = RowsLint.rows(ROWS, Map.of());

        assertThat(red).isNotEmpty();
        assertThat(RowsLint.EXEMPT.keySet()).containsExactlyInAnyOrder("sys-own", "v2-party-restart", "tunnel-stop");
        RowsLint.EXEMPT.forEach((id, why) -> assertEntryNeeded(id, why, red));
        assertThat(red).allMatch(e -> RowsLint.EXEMPT.keySet().stream().anyMatch(id -> e.startsWith(id + ":")));
    }

    // ---- F2: a read row's acts are read acts, and only then is it exempt from the precondition ----
    @Test
    void aReadRowWithAWriteAct_andNoPrecondition_isRed() {
        var row = mutateAct(ROWS, "/usr/local/lib/temper-gate/drift-read", "/usr/bin/systemctl stop temperd.service");

        assertThat(RowsLint.rows(row)).anyMatch(e -> e.startsWith("read-drift:") && e.contains("not a read act"))
                                      .anyMatch(e -> e.startsWith("read-drift:") && e.contains("kill-capable row without a precondition"));
    }

    @Test
    void aReadRowWithAConfinedAct_isRed() {
        var row = mutate(ROWS, "act: gate /usr/local/lib/temper-gate/drift-read | target: none (no hole)", "act: confined stop it | boundary: none");

        assertThat(RowsLint.rows(row)).anyMatch(e -> e.startsWith("read-drift:") && e.contains("not a read act"));
    }

    @Test
    void aReadRowWithADockerWriteVerb_isRed() {
        var row = mutateAct(ROWS, "events --since {ts} --until {ts} --filter event=create --format json", "rm -f {cid}");

        assertThat(RowsLint.rows(row)).anyMatch(e -> e.startsWith("read-sys-events:") && e.contains("not a read act"));
    }

    @Test
    void aReadRowWithOnlyReadActs_needsNoPrecondition() {
        assertThat(RowsLint.rows(ROWS)).noneMatch(e -> e.startsWith("read-drift:"));
    }

    @Test
    void aReadActWithAnExtraArgument_isNotTheReadAct() {
        var row = mutateAct(ROWS, "/usr/local/lib/temper-gate/drift-read", "/usr/local/lib/temper-gate/drift-read --fix");

        assertThat(RowsLint.rows(row)).anyMatch(e -> e.startsWith("read-drift:") && e.contains("not a read act"));
    }

    // ---- BB3: the ten dropped ids are in no rows file (bigbang-plan.md §1; C-BB-PLAN §5.3) ----
    static final String STEPS = GateData.read("host-steps.rows");

    @Test
    void theDroppedIdList_isThePlansTen() {
        assertThat(RowsLint.DROPPED_IDS).containsExactlyInAnyOrder("sockwatch-stop", "aether-terminate", "v1-closed-read", "controller-hosts-read",
                                                                   "v1-controller-restart", "kiln-stop", "temper-pg-recreate", "s3a-rollback",
                                                                   "temperd-stop", "unseed");
    }

    @Test
    void noDroppedIdAppears_inTheRealFiles() {
        assertThat(RowsLint.droppedIds(ROWS)).as("host-gates.rows").isEmpty();
        assertThat(RowsLint.droppedIds(ENTRY)).as("entry-points.rows").isEmpty();
        assertThat(RowsLint.droppedIds(STEPS)).as("host-steps.rows").isEmpty();
    }

    @Test
    void aDroppedIdInHostGatesRows_isRed() {
        RowsLint.DROPPED_IDS.forEach(id -> assertThat(RowsLint.rows(ROWS + "\nid: " + id + "\n")).as(id).anyMatch(e -> e.contains("dropped id " + id)));
    }

    @Test
    void aRowWithOnlyAnId_isRedNotAThrow() {
        assertThat(RowsLint.rows(ROWS + "\nid: lonely\n")).contains("lonely: missing kind", "lonely: missing sys", "lonely: missing act");
    }

    @Test
    void aDroppedIdInSurvivingProse_isRed() {
        assertThat(RowsLint.rows(mutate(ROWS, "those are the first act's (C-E1)", "those are the first act's (C-E1), and `unseed` leaves them"))).anyMatch(e -> e.contains("dropped id unseed"));
    }

    @Test
    void aDroppedIdInEntryPointsRows_isRed() {
        RowsLint.DROPPED_IDS.forEach(id -> assertThat(RowsLint.entryPoints(ENTRY + "\n# " + id + "\n")).as(id).anyMatch(e -> e.contains("dropped id " + id)));
    }

    @Test
    void aDroppedIdInHostStepsRows_isRed() {
        RowsLint.DROPPED_IDS.forEach(id -> assertThat(RowsLint.joins(ROWS, STEPS + "step: S8 | cloudbb-10 | - | x | " + id + "\n", ENTRY)).as(id)
                                                                                                                                      .anyMatch(e -> e.contains("dropped id " + id)));
    }

    @Test
    void aNameHoldingAnId_isNotTheId() {
        assertThat(RowsLint.droppedIds("s0a-item-7-sockwatch-stop UnseedRestoresHostTest unseeded my-unseed x_kiln-stop")).isEmpty();
        assertThat(RowsLint.droppedIds("act: gate /usr/local/lib/temper-gate/temper-pg-recreate {cid}")).anyMatch(e -> e.contains("dropped id temper-pg-recreate"));
        assertThat(RowsLint.droppedIds("a (`unseed`) b")).anyMatch(e -> e.contains("dropped id unseed"));
    }

    @Test
    void aV1ReadProgram_isNotAReadAct() {
        assertThat(RowsLint.READ_ACTS).noneMatch(r -> r.tokens().contains("v1-closed") || r.tokens().contains("controller-hosts"));
        assertThat(RowsLint.rows(mutateAct(ROWS, "/usr/local/lib/temper-gate/drift-read", "/usr/local/lib/temper-gate/controller-hosts"))).anyMatch(e -> e.startsWith("read-drift:") && e.contains("not a read act"));
    }

    // ---- BB3: hosts.map is `<block> <v2alias> <v2uid>`, no v1 column ----
    static final String MAP = GateData.read("hosts.map");

    @Test
    void hostsMap_isClean() {
        assertThat(RowsLint.hostsMapLint(MAP, ENTRY)).isEmpty();
    }

    @Test
    void aV1ColumnPairInHostsMap_isRed() {
        assertThat(RowsLint.hostsMapLint(mutate(MAP, "cloudbb-9 cloudbb-9-temper temper", "cloudbb-9 cloudbb-9 aether cloudbb-9-temper temper"), ENTRY)).anyMatch(e -> e.contains("wants 3 fields"));
    }

    @Test
    void aV1AliasInHostsMap_isRed() {
        assertThat(RowsLint.hostsMapLint(mutate(MAP, "cloudbb-9 cloudbb-9-temper temper", "cloudbb-9 cloudbb-9 temper"), ENTRY)).anyMatch(e -> e.contains("v1 alias"));
        assertThat(RowsLint.hostsMapLint(mutate(MAP, "bigboy bigboy-temper temper", "bigboy bigboy-aether temper"), ENTRY)).anyMatch(e -> e.contains("v1 alias"));
    }

    @Test
    void aV1UidInHostsMap_isRed() {
        assertThat(RowsLint.hostsMapLint(mutate(MAP, "cloudbb-10 cloudbb-10-temper temper", "cloudbb-10 cloudbb-10-temper aether"), ENTRY)).anyMatch(e -> e.contains("v1 uid"));
    }

    @Test
    void aHostsMapThatIsNotTheEntryPointsLogin_isRed() {
        assertThat(RowsLint.hostsMapLint(mutate(MAP, "cloudbb-10 cloudbb-10-temper temper", "cloudbb-10 cloudbb-10-other temper"), ENTRY)).anyMatch(e -> e.contains("is not the login"));
    }

    @Test
    void aHostsMapMissingABlock_orWithAnExtraOne_isRed() {
        assertThat(RowsLint.hostsMapLint(mutate(MAP, "cloudbb-9 cloudbb-9-temper temper\n", ""), ENTRY)).anyMatch(e -> e.contains("blocks"));
        assertThat(RowsLint.hostsMapLint(MAP + "cloudbb-11 cloudbb-11-temper temper\n", ENTRY)).anyMatch(e -> e.contains("unknown or repeated"));
    }

    // ---- helpers ----
    static String mutate(String text, String from, String to) {
        var at = text.indexOf(from);

        assertThat(at).as("mutation anchor present: %s", from).isGreaterThanOrEqualTo(0);

        return text.substring(0, at) + to + text.substring(at + from.length());
    }

    static String mutateAct(String text, String from, String to) {
        var line = text.lines().filter(l -> l.startsWith("act: ") && l.contains(from)).findFirst().orElseThrow();

        return mutate(text, line, line.replace(from, to));
    }

    static String block(String text, String id) {
        return Arrays.stream(text.split("\n\n"))
                     .filter(b -> b.stripLeading()
                                   .lines()
                                   .filter(l -> !l.startsWith("#"))
                                   .findFirst()
                                   .orElse("")
                                   .equals("id: " + id))
                     .findFirst()
                     .orElseThrow()
                     .strip();
    }

    static void assertEntryNeeded(String id, RowsLint.Exemption why, List<String> red) {
        assertThat(why.reason()).isNotBlank();
        assertThat(red).anyMatch(e -> e.startsWith(id + ":"));
        assertThat(RowsLint.rows(ROWS, withoutEntry(id))).anyMatch(e -> e.startsWith(id + ":"));
    }

    static Map<String, RowsLint.Exemption> withoutEntry(String id) {
        var copy = new LinkedHashMap<>(RowsLint.EXEMPT);

        copy.remove(id);

        return copy;
    }

    static String without(String text, String id) {
        return text.replace(block(text, id), "");
    }
}
