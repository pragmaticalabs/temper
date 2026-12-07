package org.pragmatica.temper.v2.ops.gate;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;


/// S0 G3: the lint of the gate's data files (design-v2-r13 §13.4.2, §13.4.7). The real files are clean; every mutation below is a
/// copy of a real file with one thing broken, and each must turn the lint red with the reason named. A mutation that does not apply
/// (its anchor absent from the file) fails the test, so a mutant never passes by touching nothing.
class RowsLintTest {
    static final String ROWS = GateData.read("host-gates.rows");
    static final String ENTRY = GateData.read("entry-points.rows");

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
    void thePlaceholderSet_isTheThree_inBothFiles() {
        assertThat(RowsLint.placeholders(ROWS, RowsLint.PLACEHOLDERS)).isEmpty();
        assertThat(RowsLint.placeholders(ENTRY, RowsLint.ENTRY_PLACEHOLDERS)).isEmpty();
    }

    // ---- C-V2-LAYOUT-A: temper-owned paths of a live row sit under the one prefix ----
    @Test
    void theLiveRows_runEachScriptAtItsMirroredPathUnderThePrefix() {
        assertThat(ROWS).contains("act: gate /usr/local/lib/temper-v2/gate/lib/drift-read | target:",
                                  "--slice=user.slice /usr/local/lib/temper-v2/gate/lib/alloc {bytes} | target:",
                                  "--slice=system.slice /usr/local/lib/temper-v2/gate/lib/alloc {bytes} | target:");
        assertThat(ROWS).doesNotContain(RowsLint.SUPERSEDED);
        assertThat(RowsLint.paths(ROWS)).isEmpty();
    }

    /// C-V2-LAYOUT-B (CTO C7 ruling): the two C7 acts run the narrow root program `provision/oomd-dropins` (drop-ins and `systemd-oomd` only: no ledger,
    /// no gate input), argv pinned `on` | `off` in the template; the script `seed-host` is in no live act.
    @Test
    void theC7Acts_runOomdDropinsOnOrOff_andNoActRunsSeedHost() {
        assertThat(ROWS).contains("act: gate /usr/local/lib/temper-v2/provision/oomd-dropins on | target:",
                                  "act: gate /usr/local/lib/temper-v2/provision/oomd-dropins off | target:");
        assertThat(ROWS.lines().filter(l -> l.startsWith("act: gate ") && l.contains("seed-host")).toList()).isEmpty();
        assertThat(ROWS).doesNotContain("/usr/local/sbin/");
    }

    @Test
    void aSupersededTemperGatePath_isRed() {
        assertThat(RowsLint.rows(mutateAct(ROWS, "/usr/bin/systemctl reboot", "/usr/local/lib/temper-gate/reboot")))
                .anyMatch(e -> e.startsWith("paths: ") && e.contains("names the superseded /usr/local/lib/temper-gate"))
                .anyMatch(e -> e.startsWith("paths: ") && e.contains("/usr/local/lib/temper-gate/reboot is not under /usr/local/lib/temper-v2/"));
    }

    @Test
    void aSupersededPathInProse_isRed() {
        assertThat(RowsLint.rows(mutate(ROWS, "id: reboot\n", "id: reboot\n# see /usr/local/lib/temper-gate\n"))).anyMatch(e -> e.startsWith("paths: ") && e.contains("names the superseded"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/opt/temper/x", "/usr/local/lib/temper-v2x/gate/x", "/usr/local/lib/temper-v2", "/usr/local/lib/temper-v2/", "/usr/local/lib/temper-v2/../x", "/usr/local/sbin/other",
                            "/usr/bin/other", "/usr/local/lib/temper-v2/gate/../../x", "/usr/local/sbin/seed-host"})
    void aTemperOwnedPathOutsideThePrefix_isRed(String path) {
        assertThat(RowsLint.rows(mutateAct(ROWS, "/usr/bin/systemctl reboot", path + " reboot"))).anyMatch(e -> e.startsWith("paths: ") && e.contains(path + " is not under"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/usr/local/lib/temper-v2/gate/lib/x", "/usr/local/lib/temper-v2/provision/temper-provision", "/usr/bin/docker", "/usr/bin/systemctl", "/usr/bin/systemd-run"})
    void aPathUnderThePrefixOrOnTheAllowList_isClean(String path) {
        assertThat(RowsLint.paths(mutateAct(ROWS, "/usr/bin/systemctl reboot", path + " reboot"))).isEmpty();
    }

    /// C-V245-R1 F3: every path a live act names is checked, wherever it sits in the token: after an `=` (`--opt=/x`), in a `confined` act's body,
    /// behind a backtick or a parenthesis. A socket URL (`unix:///...`) is not a path.
    @ParameterizedTest
    @ValueSource(strings = {"--opt=/x", "--opt=/usr/local/lib/temper-v2/../x", "--opt=/usr/local/sbin/other", "--a=--b=/x"})
    void aPathBehindAnEquals_isRed(String token) {
        assertThat(RowsLint.rows(mutateAct(ROWS, "/usr/bin/systemctl reboot", "/usr/bin/systemctl " + token + " reboot"))).anyMatch(e -> e.startsWith("paths: ") && e.contains(token.substring(token.lastIndexOf('=') + 1)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"--opt=/usr/local/lib/temper-v2/gate/lib/x", "--opt=unix:///var/run/docker.sock", "--opt=a/b", "--opt=/usr/bin/docker"})
    void aPathBehindAnEqualsUnderThePrefixOrAllowed_isClean(String token) {
        assertThat(RowsLint.paths(mutateAct(ROWS, "/usr/bin/systemctl reboot", "/usr/bin/systemctl " + token + " reboot"))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"write /etc/shadow", "write `/etc/shadow`", "run (/opt/x) now", "write --to=/etc/x", "write /usr/local/lib/temper-v2/../x"})
    void aPathInAConfinedActsBody_outsideThePrefix_isRed(String body) {
        var rows = ROWS.replace("act: confined `systemd-run --user -p MemoryMax=256M …` and its OOM / `RuntimeMaxSec` end | boundary:", "act: confined " + body + " | boundary:");

        assertThat(rows).as("the mutation took").isNotEqualTo(ROWS);
        assertThat(RowsLint.paths(rows)).as(body).isNotEmpty().allMatch(e -> e.startsWith("paths: "));
    }

    @Test
    void aConfinedActsBodyUnderThePrefix_andItsBoundaryProse_areClean() {
        var rows = ROWS.replace("act: confined `systemd-run --user -p MemoryMax=256M …` and its OOM / `RuntimeMaxSec` end | boundary:",
                                "act: confined write `/usr/local/lib/temper-v2/x` and (/usr/bin/docker) | boundary: reads /etc/subuid and /etc/shadow;");

        assertThat(rows).as("the mutation took").isNotEqualTo(ROWS);
        assertThat(RowsLint.paths(rows)).isEmpty();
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
        assertThat(RowsLint.placeholders(mutate(ROWS, "reach: the test unit", "reach: the test unit <Z>"), RowsLint.PLACEHOLDERS)).anyMatch(e -> e.contains("placeholder <Z>"));
    }

    @Test
    void aLostPlaceholder_isRed() {
        assertThat(RowsLint.placeholders(ROWS.replace("<A>", "A").replace("<D>", "D").replace("<T>", "T"), RowsLint.PLACEHOLDERS)).anyMatch(e -> e.contains("want all of"));
    }

    @Test
    void entryPointsLosingItsTemperPlaceholder_isRed() {
        assertThat(RowsLint.entryPoints(ENTRY.replace("<T>", "T"))).anyMatch(e -> e.contains("want all of"));
    }

    @Test
    void anAetherUidPlaceholderInEntryPoints_isRed() {
        assertThat(RowsLint.entryPoints(mutate(ENTRY, "read: D1, D7 and D12 at each boundary", "read: D1, D7 and D12 at each boundary <A>"))).anyMatch(e -> e.contains("placeholder <A>"));
    }

    @Test
    void aFixtureDigestPlaceholderInEntryPoints_isRed() {
        assertThat(RowsLint.entryPoints(mutate(ENTRY, "read: D1, D7 and D12 at each boundary", "read: D1, D7 and D12 at each boundary <D>"))).anyMatch(e -> e.contains("placeholder <D>"));
    }

    @Test
    void aFourthPlaceholderInEntryPoints_isRed() {
        assertThat(RowsLint.entryPoints(mutate(ENTRY, "<T>", "<Q>"))).anyMatch(e -> e.contains("placeholder <Q>"));
    }

    // ---- mutations: entry-points.rows ----
    @Test
    void anEntryPointOnAnUnknownHost_isRed() {
        assertThat(RowsLint.entryPoints(mutate(ENTRY,
                                               "hosts: bigboy\nsteps: no",
                                               "hosts: bigboy2\nsteps: no"))).anyMatch(e -> e.contains("'bigboy2' is not one of"));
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

    // ---- reaching rows, ids and gate templates ----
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
        var row = mutateAct(ROWS, "/usr/local/lib/temper-v2/gate/lib/drift-read", "/usr/bin/systemctl stop temperd.service");

        assertThat(RowsLint.rows(row)).anyMatch(e -> e.startsWith("read-drift:") && e.contains("not a read act"))
                                      .anyMatch(e -> e.startsWith("read-drift:") && e.contains("kill-capable row without a precondition"));
    }

    @Test
    void aReadRowWithAConfinedAct_isRed() {
        var row = mutate(ROWS, "act: gate /usr/local/lib/temper-v2/gate/lib/drift-read | target: none (no hole)", "act: confined stop it | boundary: none");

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
        var row = mutateAct(ROWS, "/usr/local/lib/temper-v2/gate/lib/drift-read", "/usr/local/lib/temper-v2/gate/lib/drift-read --fix");

        assertThat(RowsLint.rows(row)).anyMatch(e -> e.startsWith("read-drift:") && e.contains("not a read act"));
    }

    @Test
    void aRowWithOnlyAnId_isRedNotAThrow() {
        assertThat(RowsLint.rows(ROWS + "\nid: lonely\n")).contains("lonely: missing kind", "lonely: missing sys", "lonely: missing act");
    }

    // ---- C-V224-R1 4: one test per survived mutant of the 14 (rl-01..rl-10) ----
    @Test
    void aRowMissingAnyRequiredKey_isRedNamingTheKey() {
        for (var key : RowsLint.ROW_REQUIRED) {
            if (!key.equals("id") && !key.equals("act")) {
                assertThat(RowsLint.rows(dropKey(ROWS, "agent-stop", key))).as(key).contains("agent-stop: missing " + key);
            }
        }
    }

    @Test
    void aReadRowWithOneReadActAndOneWriteAct_isStillKillCapable() {
        var row = mutate(ROWS,
                         "act: gate /usr/local/lib/temper-v2/gate/lib/drift-read | target: none (no hole)\n",
                         "act: gate /usr/local/lib/temper-v2/gate/lib/drift-read | target: none (no hole)\nact: gate /usr/bin/systemctl stop temperd.service | target: x\n");

        assertThat(RowsLint.rows(row)).anyMatch(e -> e.startsWith("read-drift:") && e.contains("kill-capable row without a precondition"));
    }

    @Test
    void aKillCapableRowWithABlankPrecondition_isRed() {
        var row = mutate(ROWS, "pre: identity at the object (the agent, production; C-P2); in a host test, v2-party other-work = 0", "pre: ");

        assertThat(RowsLint.rows(row)).anyMatch(e -> e.contains("kill-capable row without a precondition"));
    }

    @Test
    void aReadActWhoseLastWordGrows_isNotTheReadAct() {
        var row = mutateAct(ROWS, "docker.sock events --since", "docker.sock eventsX --since");

        assertThat(RowsLint.rows(row)).anyMatch(e -> e.startsWith("read-sys-events:") && e.contains("not a read act"));
    }

    @Test
    void aConfinedActNamingTheReadProgram_isNotAReadAct() {
        var row = mutate(ROWS,
                         "act: gate /usr/local/lib/temper-v2/gate/lib/drift-read | target: none (no hole)",
                         "act: confined /usr/local/lib/temper-v2/gate/lib/drift-read | boundary: x");

        assertThat(RowsLint.rows(row)).anyMatch(e -> e.startsWith("read-drift:") && e.contains("not a read act"));
    }

    @Test
    void aStrayCloseBrace_isAMalformedHole() {
        assertThat(RowsLint.rows(mutateAct(ROWS, "/usr/bin/systemctl reboot", "/usr/bin/systemctl reboot cid}"))).anyMatch(e -> e.contains("malformed hole token 'cid}'"));
    }

    @Test
    void aTypedHoleWithAGlobParameter_isRed() {
        assertThat(RowsLint.rows(mutate(ROWS, "rm -f {cid} |", "rm -f {cid:*} |"))).anyMatch(e -> e.contains("pattern or shell character"));
    }

    @Test
    void aPlainTokenWithAQuestionMark_isRed() {
        assertThat(RowsLint.rows(mutateAct(ROWS, "/usr/bin/systemctl reboot", "/usr/bin/systemctl reboot a?"))).anyMatch(e -> e.contains("pattern or shell character"));
    }

    @Test
    void aPlainTokenWithADollar_isRed() {
        assertThat(RowsLint.rows(mutateAct(ROWS, "/usr/bin/systemctl reboot", "/usr/bin/systemctl reboot $HOME"))).anyMatch(e -> e.contains("pattern or shell character"));
    }

    @Test
    void anEntryGateFlagNotYesNo_isRed() {
        assertThat(RowsLint.entryPoints(mutate(ENTRY, "steps: no\ngate: no", "steps: no\ngate: maybe"))).anyMatch(e -> e.contains("gate 'maybe' is not yes|no"));
    }

    /// The real file with `key`'s line removed from the block of row `rowId`.
    static String dropKey(String text, String rowId, String key) {
        return Arrays.stream(text.split("\n\n", -1))
                     .map(block -> ("\n" + block + "\n").contains("\nid: " + rowId + "\n")
                                   ? block.lines().filter(l -> !l.startsWith(key + ": ")).collect(Collectors.joining("\n"))
                                   : block)
                     .collect(Collectors.joining("\n\n"));
    }

    @Test
    void aV1ReadProgram_isNotAReadAct() {
        assertThat(RowsLint.READ_ACTS).noneMatch(r -> r.tokens().contains("v1-closed") || r.tokens().contains("controller-hosts"));
        assertThat(RowsLint.rows(mutateAct(ROWS, "/usr/local/lib/temper-v2/gate/lib/drift-read", "/usr/local/lib/temper-gate/controller-hosts"))).anyMatch(e -> e.startsWith("read-drift:") && e.contains("not a read act"));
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
