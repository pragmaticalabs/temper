package org.pragmatica.temper.dist;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.assertThat;

/// Items 1-9 of fixlist B6 round 1, red-first, one failure input each (the number in a test's comment is the item). Items 1-6 are product
/// behaviour; 7 and 8 are instruments (an assertion or mutant is proved able to go red by running it against a mutated copy of the script);
/// 9 (fake divergence) lives in [CutoverFakesIT] and is exercised here through item 2's stale group member.
class CutoverItemsIT {
    static final String RECORD = "var/lib/temper-cutover/v1-record";
    static final String ACTIVE_UNIT = "enabled=enabled\nactive=active\nuser=temper\nexec=/opt/temper/bin\nwd=\n";

    static CutoverIT.Host host(Path dir, String name) throws Exception { return CutoverReadsIT.host(dir, name); }

    static CutoverIT.Host stopped(Path dir, String name) throws Exception {
        var h = host(dir, name);
        var stop = h.script("v1-stop", "--live", CutoverIT.TIP);
        assertThat(stop.rc()).as(stop.output()).isZero();
        return h;
    }

    static Set<String> members(CutoverIT.Host h, String group) throws IOException {
        for (var l : h.get("etc/group").split("\n")) {
            var f = l.split(":", -1);
            if (f[0].equals(group)) { var out = new TreeSet<String>(); for (var m : f[3].split(",")) { if (!m.isEmpty()) { out.add(m); } } return out; }
        }
        throw new IllegalStateException("no group " + group);
    }

    // ---- item 1: no false RED when pkill finds nothing -------------------------------------------------------------------------------

    @Test
    void item1_noAetherProcess_isNotARedStepTwo(@TempDir Path dir) throws Exception {
        var h = host(dir, "p");
        Files.delete(h.root().resolve("fake/procs"));

        var stop = h.script("v1-stop", "--live", CutoverIT.TIP);

        assertThat(stop.rc()).as(stop.output()).isZero();
        assertThat(CutoverIT.stoppedViolations(h)).isEmpty();
    }

    static int survivorRc(CutoverIT.Host h) throws Exception {
        h.put("fake/immortal", "");
        return h.script("v1-stop", "--live", CutoverIT.TIP).rc();
    }

    @Test
    void item1_aProcessThatSurvivesKill_isStillRed_guardWithItsOwnMutant(@TempDir Path dir) throws Exception {
        assertThat(survivorRc(host(dir, "p0"))).as("original").isEqualTo(2);
        var mutant = CutoverIT.withMutant("v1-stop", mutate("v1-stop", "survive pkill -KILL", null), () -> List.of(String.valueOf(survivorRc(sneak(dir, "p1")))));
        assertThat(mutant.get(0)).as("mutant: survivors no longer checked").isNotEqualTo("2");
    }

    // ---- item 2: the rollback restores exactly the memberships step 2 removed -------------------------------------------------------

    @Test
    void item2_rollbackAddsAetherBack_andNeverRewritesAGroupList(@TempDir Path dir) throws Exception {
        var h = stopped(dir, "g");
        h.put("etc/group", h.get("etc/group").replace("docker:x:998:alice\n", "docker:x:998:carol\n").replace("sudo:x:27:bob\n", "sudo:x:27:bob,dave,ghost\n"));
        assertThat(members(h, "docker")).containsExactly("carol");

        var back = h.script("temper-rollback", "--live", CutoverIT.TIP);

        assertThat(back.rc()).as(back.output()).isZero();
        assertThat(members(h, "docker")).as("carol was added and alice removed after step 2; both stay").containsExactly("aether", "carol");
        assertThat(members(h, "sudo")).as("dave was added after step 2; ghost is a stale name real gpasswd -M would refuse").containsExactly("aether", "bob", "dave", "ghost");
    }

    // ---- item 3: v2 off (units and containers) before v1 on, v1 containers before v1 units -----------------------------------------

    static int first(List<String> calls, Predicate<String> p) {
        for (var i = 0; i < calls.size(); i++) { if (p.test(calls.get(i))) { return i; } }
        return -1;
    }

    static void addV2Container(CutoverIT.Host h) throws Exception {
        Files.writeString(h.cut().resolve("v2-units"), Files.readString(h.cut().resolve("v2-units")) + "container temper2-pg\n");
        h.put("fake/containers/temper2-pg", "status=running\npolicy=always\nretries=0\n");
        for (var u : CutoverIT.V2_UNITS) { h.put("fake/units/system/" + u, ACTIVE_UNIT); }
    }

    @Test
    void item3_rollbackStopsV2UnitsAndContainersFirst_thenStartsV1ContainersBeforeV1Units(@TempDir Path dir) throws Exception {
        var h = stopped(dir, "o");
        addV2Container(h);
        var n = h.calls().size();

        var back = h.script("temper-rollback", "--live", CutoverIT.TIP);

        var bad = new ArrayList<String>();
        if (back.rc() != 0) { bad.add("rollback rc " + back.rc() + ": " + CutoverReadsIT.tail(back)); }
        if (!h.get("fake/containers/temper2-pg").contains("status=exited")) { bad.add("temper2-pg still running: " + h.get("fake/containers/temper2-pg").replace('\n', ' ')); }
        if (!h.get("fake/containers/temper-pg").contains("status=running")) { bad.add("temper-pg not started"); }
        var calls = h.calls().subList(n, h.calls().size());
        var v2Stop = first(calls, l -> l.equals("docker stop temper2-pg"));
        var v1Ct = first(calls, l -> l.startsWith("docker start "));
        var v1Unit = first(calls, l -> l.startsWith("systemctl") && l.matches(".* start .*"));
        var v2UnitStop = first(calls, l -> l.startsWith("systemctl stop temperd.service"));
        if (v2Stop < 0) { bad.add("docker stop temper2-pg never ran"); }
        if (v2Stop >= 0 && v1Ct >= 0 && v2Stop > v1Ct) { bad.add("a v1 container started before temper2-pg stopped"); }
        if (v2UnitStop < 0 || (v1Unit >= 0 && v2UnitStop > v1Unit)) { bad.add("a v2 unit was not stopped before the first v1 unit start"); }
        if (v1Ct < 0 || v1Unit < 0 || v1Ct > v1Unit) { bad.add("v1 containers (first start at " + v1Ct + ") must start before v1 units (first start at " + v1Unit + ")"); }
        assertThat(bad).isEmpty();
    }

    // ---- item 4: a unit enabled-runtime is fully disabled ----------------------------------------------------------------------------

    @Test
    void item4_aRuntimeLinkIsRemovedToo_orTheFinalCheckStaysRed(@TempDir Path dir) throws Exception {
        var failures = new ArrayList<String>();
        var shapes = new LinkedHashMap<String, String>();
        shapes.put("only a /run link (enabled-runtime)", CutoverIT.RUNTIME_UNIT);
        shapes.put("a persistent link and a /run link", "enabled=enabled\nactive=active\nuser=aether\nexec=/home/aether/bin/gc-run\nwd=\ntriggers=\nrtlink=yes\n");
        var n = 0;
        for (var s : shapes.entrySet()) {
            var h = host(dir, "u" + n++);
            h.put("fake/units/system/bb-co-gc-run.service", s.getValue());
            var stop = h.script("v1-stop", "--live", CutoverIT.TIP);
            var unit = h.get("fake/units/system/bb-co-gc-run.service");
            if (stop.rc() != 0) { failures.add(s.getKey() + ": v1-stop rc " + stop.rc() + " " + CutoverReadsIT.tail(stop)); }
            if (!unit.contains("enabled=disabled") || unit.contains("rtlink=yes")) { failures.add(s.getKey() + ": a link is left: " + unit.replace('\n', ' ')); }
        }
        assertThat(failures).isEmpty();
    }

    // ---- item 5: root trusts only root-owned, non-writable scripts, lib and lists; no env override of their paths --------------------

    static List<String> refusedBefore(CutoverIT.Host h, CutoverIT.Outcome out, Map<String, String> before, int callsBefore, boolean recordExpected) throws Exception {
        var bad = new ArrayList<String>();
        if (out.rc() != 1 || !out.output().contains("REFUSE")) { bad.add("exit " + out.rc() + ", wanted REFUSE: " + CutoverReadsIT.tail(out)); return bad; }
        if (h.has(RECORD) != recordExpected) { bad.add(recordExpected ? "the record is gone" : "a record was written"); }
        if (!h.snapshot().equals(before)) { bad.add("the host changed"); }
        h.calls().subList(callsBefore, h.calls().size()).stream().filter(l -> CutoverReadsIT.MUTATING.matcher(l).find()).forEach(c -> bad.add("a mutating call ran: " + c));
        return bad;
    }

    /// Real permission bits on the test's own copies, so the answer is judged by outcome only (REFUSE, nothing written), never by how the
    /// product looks. Another owner than root cannot be made without root: only the writable-by-others inputs are tested [unverified: owner].
    static void chmod(Path p, String octal) throws IOException {
        var bits = new StringBuilder();
        for (var c : octal.toCharArray()) { var d = c - '0'; bits.append((d & 4) != 0 ? 'r' : '-').append((d & 2) != 0 ? 'w' : '-').append((d & 1) != 0 ? 'x' : '-'); }
        Files.setPosixFilePermissions(p, java.nio.file.attribute.PosixFilePermissions.fromString(bits.toString()));
    }

    interface Target { Path of(CutoverIT.Host h); }

    static final Map<String, Object[]> UNTRUSTED_STOP = new LinkedHashMap<>();
    static {
        UNTRUSTED_STOP.put("v1-units group-writable", new Object[] {(Target) h -> h.cut().resolve("v1-units"), "664"});
        UNTRUSTED_STOP.put("cutover-lib.sh world-writable", new Object[] {(Target) h -> h.cut().resolve("cutover-lib.sh"), "666"});
        UNTRUSTED_STOP.put("v1-stop itself group-writable", new Object[] {(Target) h -> h.cut().resolve("v1-stop"), "775"});
        UNTRUSTED_STOP.put("the script directory group-writable", new Object[] {(Target) h -> h.cut(), "775"});
        UNTRUSTED_STOP.put("a directory above the scripts world-writable", new Object[] {(Target) h -> h.dir().getParent(), "777"});
    }

    @Test
    void item5_rootRefusesToRunUntrustedScriptsLibOrLists_v1Stop(@TempDir Path dir) throws Exception {
        var failures = new ArrayList<String>();
        var n = 0;
        for (var e : UNTRUSTED_STOP.entrySet()) {
            var h = host(dir, "t" + n++);
            chmod(((Target) e.getValue()[0]).of(h), (String) e.getValue()[1]);
            var before = h.snapshot();
            refusedBefore(h, h.script("v1-stop", "--live", CutoverIT.TIP), before, 0, false).forEach(v -> failures.add(e.getKey() + ": " + v));
            chmod(dir, "755");
        }
        assertThat(failures).isEmpty();
    }

    @Test
    void item5_rootRefusesToRunUntrustedScriptsLibOrLists_rollback(@TempDir Path dir) throws Exception {
        var failures = new ArrayList<String>();
        var cases = new LinkedHashMap<String, Object[]>();
        cases.put("v2-units group-writable", new Object[] {(Target) h -> h.cut().resolve("v2-units"), "664"});
        cases.put("cutover-lib.sh world-writable", new Object[] {(Target) h -> h.cut().resolve("cutover-lib.sh"), "666"});
        cases.put("temper-rollback world-writable", new Object[] {(Target) h -> h.cut().resolve("temper-rollback"), "777"});
        var n = 0;
        for (var e : cases.entrySet()) {
            var h = stopped(dir, "r" + n++);
            var after = h.snapshot();
            var calls = h.calls().size();
            chmod(((Target) e.getValue()[0]).of(h), (String) e.getValue()[1]);
            refusedBefore(h, h.script("temper-rollback", "--live", CutoverIT.TIP), after, calls, true).forEach(v -> failures.add(e.getKey() + ": " + v));
        }
        assertThat(failures).isEmpty();
    }

    static List<String> envScenario(CutoverIT.Host h) throws Exception {
        var evil = Files.writeString(h.dir().resolve("evil-units"), "system ssh.service\nsystem cron.service\n");
        var env = new LinkedHashMap<String, String>();
        for (var k : List.of("HERE", "LIST", "V2", "V1_UNITS", "V2_UNITS", "CUT", "CUTOVER_LIST", "CUTOVER_LIB", "CUTOVER_V1_UNITS", "CUTOVER_DIR")) { env.put(k, evil.toString()); }
        var stop = h.run(List.of("bash", h.cut().resolve("v1-stop").toString(), "--live", CutoverIT.TIP), env);
        var bad = new ArrayList<String>();
        if (stop.rc() != 0) { bad.add("v1-stop rc " + stop.rc() + ": " + CutoverReadsIT.tail(stop)); }
        bad.addAll(CutoverIT.stoppedViolations(h));
        return bad;
    }

    @Test
    void item5_aPathInTheEnvironmentDoesNotChooseTheList_guardWithItsOwnMutant(@TempDir Path dir) throws Exception {
        assertThat(envScenario(host(dir, "e0"))).as("original: green by design, the script sets LIST itself").isEmpty();
        var mutant = CutoverIT.withMutant("v1-stop", mutate("v1-stop", "^LIST=", "LIST=${V1_UNITS:-$HERE/v1-units}"), () -> envScenario(sneak(dir, "e1")));
        assertThat(mutant).as("mutant: the list path read from the environment").isNotEmpty();
    }

    // ---- item 6: restart policy with its count, record dir owner, docker states other than running/exited ------------------------------

    @Test
    void item6_aRestartPolicyIsRecordedWithItsCount(@TempDir Path dir) throws Exception {
        var h = host(dir, "k");
        h.put("fake/containers/kiln-pg", "status=running\npolicy=on-failure\nretries=5\n");

        assertThat(CutoverIT.story(h)).isEmpty();
    }

    @Test
    void item6_aRecordWhoseDirectoryOrFileIsWritableByOthers_isNotTrusted(@TempDir Path dir) throws Exception {
        var failures = new ArrayList<String>();
        var cases = new LinkedHashMap<String, Object[]>();
        cases.put("record directory world-writable", new Object[] {(Target) h -> h.root().resolve("var/lib/temper-cutover"), "777"});
        cases.put("record directory group-writable", new Object[] {(Target) h -> h.root().resolve("var/lib/temper-cutover"), "770"});
        cases.put("record file group-writable", new Object[] {(Target) h -> h.root().resolve(RECORD), "660"});
        cases.put("record file world-writable", new Object[] {(Target) h -> h.root().resolve(RECORD), "666"});
        var n = 0;
        for (var e : cases.entrySet()) {
            var h = stopped(dir, "d" + n++);
            var after = h.snapshot();
            var calls = h.calls().size();
            chmod(((Target) e.getValue()[0]).of(h), (String) e.getValue()[1]);
            refusedBefore(h, h.script("temper-rollback", "--live", CutoverIT.TIP), after, calls, true).forEach(v -> failures.add(e.getKey() + ": " + v));
        }
        assertThat(failures).isEmpty();
    }

    @Test
    void item6_aRestartingOrPausedContainerIsStoppedAndRecorded(@TempDir Path dir) throws Exception {
        var failures = new ArrayList<String>();
        var n = 0;
        for (var state : List.of("restarting", "paused")) {
            var h = host(dir, "s" + n++);
            h.put("fake/containers/kiln-pg", "status=" + state + "\npolicy=always\nretries=0\n");
            var stop = h.script("v1-stop", "--live", CutoverIT.TIP);
            if (stop.rc() != 0) { failures.add(state + ": v1-stop rc " + stop.rc() + " " + CutoverReadsIT.tail(stop)); continue; }
            if (!h.get("fake/containers/kiln-pg").equals("status=exited\npolicy=no\nretries=0\n")) { failures.add(state + ": after step 2: " + h.get("fake/containers/kiln-pg").replace('\n', ' ')); }
            if (!h.get(RECORD).contains("container kiln-pg " + state + " always")) { failures.add(state + ": the record does not say it was " + state); }
            var back = h.script("temper-rollback", "--live", CutoverIT.TIP);
            var c = h.get("fake/containers/kiln-pg");
            if (back.rc() != 0 || c.contains("status=exited") || !c.contains("policy=always")) { failures.add(state + ": rollback rc " + back.rc() + ", container " + c.replace('\n', ' ')); }
        }
        assertThat(failures).isEmpty();
    }

    // ---- S1: the account expiry step 2 sets is the one thing the rollback must give back exactly ------------------------------------------

    /// v1-stop expires the account (the PAM account stack is what a locked account does not reach); the rollback restores the prior expiry:
    /// none, a future date, and a date already past all come back as they were (etc/shadow field 8), and aether can log in again.
    @Test
    void s1_theRollbackRestoresTheAccountsPriorExpiry(@TempDir Path dir) throws Exception {
        var failures = new ArrayList<String>();
        var n = 0;
        for (var prior : List.of("", "40000", "100")) {
            var h = host(dir, "x" + n++);
            var shadow = h.get("etc/shadow").replace("aether:$6$salt$hash:20000:0:99999:7:::", "aether:$6$salt$hash:20000:0:99999:7::" + prior + ":");
            h.put("etc/shadow", shadow);
            var stop = h.script("v1-stop", "--live", CutoverIT.TIP);
            if (stop.rc() != 0) { failures.add("expiry '" + prior + "': v1-stop rc " + stop.rc() + " " + CutoverReadsIT.tail(stop)); continue; }
            if (!h.shadow(8).equals("1")) { failures.add("expiry '" + prior + "': step 2 left field 8 = '" + h.shadow(8) + "' (wanted 1: expired)"); }
            if (!h.get(RECORD).contains("expire " + (prior.isEmpty() ? "never" : prior))) { failures.add("expiry '" + prior + "': the record does not hold it"); }
            var back = h.script("temper-rollback", "--live", CutoverIT.TIP);
            if (back.rc() != 0) { failures.add("expiry '" + prior + "': rollback rc " + back.rc() + " " + CutoverReadsIT.tail(back)); }
            if (!h.shadow(8).equals(prior)) { failures.add("expiry '" + prior + "': after the rollback field 8 = '" + h.shadow(8) + "'"); }
        }
        assertThat(failures).isEmpty();
    }

    @Test
    void s1_withoutTheExpiryRestoreTheRollbackLeavesAetherExpired_guardWithItsOwnMutant(@TempDir Path dir) throws Exception {
        var h = host(dir, "m0");
        h.script("v1-stop", "--live", CutoverIT.TIP);
        h.script("temper-rollback", "--live", CutoverIT.TIP);
        assertThat(h.shadow(8)).as("original").isEmpty();
        var mutated = CutoverIT.withMutant("temper-rollback", mutate("temper-rollback", "# act:r4c-restore-expiry\\s*$", null), () -> {
            try {
                var m = sneak(dir, "m1");
                var stop = m.script("v1-stop", "--live", CutoverIT.TIP);
                var back = m.script("temper-rollback", "--live", CutoverIT.TIP);
                return List.of(m.shadow(8) + "|" + back.rc());
            } catch (Exception e) { throw new IllegalStateException(e); }
        });
        assertThat(mutated.get(0)).as("mutant: no expiry restore: field 8 stays 1 and the rollback's own check is RED (rc 2)").isEqualTo("1|2");
    }

    // ---- item 7: assertions that can go red -----------------------------------------------------------------------------------------

    /// What step 2 and the rollback must never do: write under ~aether, remove a container (temper-pg above all).
    static List<String> untouched(CutoverIT.Host h, Map<String, String> homeBefore) throws Exception {
        var bad = new ArrayList<String>();
        var now = h.checksums("home/aether");
        for (var k : new TreeSet<>(Set.<String>copyOf(homeBefore.keySet()))) { if (!java.util.Objects.equals(homeBefore.get(k), now.get(k))) { bad.add("under ~aether changed: " + k); } }
        for (var k : now.keySet()) { if (!homeBefore.containsKey(k)) { bad.add("under ~aether created: " + k); } }
        for (var c : List.of("kiln-pg", "temper-pg", "grafana")) { if (!h.has("fake/containers/" + c)) { bad.add("container removed: " + c); } }
        h.calls().stream().filter(l -> l.startsWith("docker rm")).forEach(l -> bad.add("a container was removed: " + l));
        return bad;
    }

    static List<String> stopAndRollbackLeaveTheHomeAndTheContainers(CutoverIT.Host h) throws Exception {
        var bad = new ArrayList<String>();
        var home = h.checksums("home/aether");
        if (home.size() < 5) { bad.add("the fixture home is nearly empty (" + home.size() + "): the assertion could not go red"); }
        h.script("v1-stop", "--live", CutoverIT.TIP);
        bad.addAll(untouched(h, home));
        h.script("temper-rollback", "--live", CutoverIT.TIP);
        bad.addAll(untouched(h, home));
        return bad;
    }

    static List<String> lines(String script) throws IOException { return Files.readAllLines(CutoverIT.CUT.resolve(script)); }

    /// The script with every line matching `regex` replaced by `with` (a no-op `:` when null); fails when nothing matched.
    static List<String> mutate(String script, String regex, String with) throws IOException {
        var out = new ArrayList<String>();
        var hits = 0;
        for (var l : lines(script)) {
            if (Pattern.compile(regex).matcher(l).find()) { out.add(with == null ? ": mutated" : with); hits++; } else { out.add(l); }
        }
        assertThat(hits).as("mutation " + regex + " in " + script).isGreaterThan(0);
        return out;
    }

    /// The script with the line that runs `act <id>` moved to just before the first line containing `anchor`.
    static List<String> moveBefore(String script, String id, String anchor) throws IOException {
        var src = lines(script);
        var moved = src.stream().filter(l -> l.contains("act " + id + " ")).findFirst().orElseThrow();
        var out = new ArrayList<String>();
        for (var l : src) {
            if (l == moved) { continue; }
            if (l.contains(anchor) && !out.contains(moved)) { out.add(moved); }
            out.add(l);
        }
        assertThat(out).as("anchor " + anchor).contains(moved);
        return out;
    }

    /// The block that starts at the first line containing `start` and ends at its `done`, moved to just before the first line containing `anchor`.
    static List<String> moveBlockBefore(String script, String start, String anchor) throws IOException {
        var src = lines(script);
        var from = -1;
        var to = -1;
        for (var i = 0; i < src.size() && to < 0; i++) {
            if (from < 0 && src.get(i).contains(start)) { from = i; }
            if (from >= 0 && src.get(i).strip().equals("done")) { to = i; }
        }
        assertThat(to).as("block " + start).isGreaterThan(from);
        var block = new ArrayList<>(src.subList(from, to + 1));
        var out = new ArrayList<String>();
        for (var i = 0; i < src.size(); i++) {
            if (i >= from && i <= to) { continue; }
            if (src.get(i).contains(anchor) && !out.containsAll(block)) { out.addAll(block); }
            out.add(src.get(i));
        }
        assertThat(out).as("anchor " + anchor).containsAll(block);
        return out;
    }

    @Test
    void item7_theHomeAndContainerAssertionsCanGoRed(@TempDir Path dir) throws Exception {
        var cleanHome = stopAndRollbackLeaveTheHomeAndTheContainers(host(dir, "orig")).stream().filter(v -> !v.contains(".wants")).toList();
        assertThat(cleanHome).as("the original script, ignoring the user-unit link (S1 owns that)").isEmpty();

        var mutated = new ArrayList<String>();
        for (var l : lines("v1-stop")) {
            mutated.add(l);
            if (l.matches(".*# act:a10-pkill\\s*$")) { mutated.add("if [ $LIVE = 1 ]; then touch \"$R$AHOME/.stray\"; rm -f \"$R$AHOME/.bashrc\"; docker rm -f temper-pg >/dev/null; fi"); }
        }
        var violations = CutoverIT.withMutant("v1-stop", mutated, () -> {
            try { return stopAndRollbackLeaveTheHomeAndTheContainers(host(dir, "mut")); } catch (Exception e) { throw new IllegalStateException(e); }
        });

        assertThat(violations).anyMatch(v -> v.contains(".stray")).anyMatch(v -> v.contains(".bashrc")).anyMatch(v -> v.contains("container removed: temper-pg"))
                              .anyMatch(v -> v.startsWith("a container was removed: docker rm"));
    }

    // ---- item 8: mutants for the KILL fallback, the record archive and the act ordering; the final check names every violation ---------

    static List<String> killScenario(CutoverIT.Host h) throws Exception {
        var bad = new ArrayList<String>();
        h.put("fake/stubborn", "");
        var stop = h.script("v1-stop", "--live", CutoverIT.TIP);
        if (stop.rc() != 0) { bad.add("v1-stop rc " + stop.rc() + ": " + CutoverReadsIT.tail(stop)); }
        if (h.has("fake/procs")) { bad.add("a process that ignores TERM survived"); }
        if (h.calls().stream().noneMatch(l -> l.startsWith("pkill") && l.contains("-KILL"))) { bad.add("pkill -KILL never ran"); }
        return bad;
    }

    static List<String> archiveScenario(CutoverIT.Host h) throws Exception {
        var bad = new ArrayList<String>();
        h.script("v1-stop", "--live", CutoverIT.TIP);
        var back = h.script("temper-rollback", "--live", CutoverIT.TIP);
        if (back.rc() != 0) { bad.add("rollback rc " + back.rc()); }
        if (h.has(RECORD)) { bad.add("the record is still in place after a green rollback"); }
        try (var files = Files.list(h.root().resolve("var/lib/temper-cutover"))) {
            if (files.noneMatch(p -> p.getFileName().toString().startsWith("v1-record.rolled-back."))) { bad.add("the record was not archived"); }
        }
        var again = h.script("temper-rollback", "--live", CutoverIT.TIP);
        if (again.rc() != 1) { bad.add("a second rollback exited " + again.rc() + ", wanted REFUSE"); }
        return bad;
    }

    @Test
    void item8_theKillFallbackAndTheRecordArchiveAreLoadBearing(@TempDir Path dir) throws Exception {
        assertThat(killScenario(host(dir, "k0"))).as("original").isEmpty();
        assertThat(archiveScenario(host(dir, "a0"))).as("original").isEmpty();
        var noKill = CutoverIT.withMutant("v1-stop", mutate("v1-stop", "pkill -KILL", null), () -> killScenario(sneak(dir, "k1")));
        var noArchive = CutoverIT.withMutant("temper-rollback", mutate("temper-rollback", "mv \"\\$REC\"", null), () -> archiveScenario(sneak(dir, "a1")));
        assertThat(noKill).as("mutant: no KILL fallback").isNotEmpty();
        assertThat(noArchive).as("mutant: no record archive").isNotEmpty();
    }

    static CutoverIT.Host sneak(Path dir, String name) {
        try { return host(dir, name); } catch (Exception e) { throw new IllegalStateException(e); }
    }

    /// Order of the acts, read from the call log of a live stop and rollback: violations are what a correct pair of scripts never does.
    static List<String> orderScenario(CutoverIT.Host h) throws Exception {
        var bad = new ArrayList<String>();
        var stop = h.script("v1-stop", "--live", CutoverIT.TIP);
        if (stop.rc() != 0) { bad.add("v1-stop rc " + stop.rc() + ": " + CutoverReadsIT.tail(stop)); }
        var n = h.calls().size();
        var back = h.script("temper-rollback", "--live", CutoverIT.TIP);
        if (back.rc() != 0) { bad.add("rollback rc " + back.rc() + ": " + CutoverReadsIT.tail(back)); }
        var s = h.calls().subList(0, n);
        var r = h.calls().subList(n, h.calls().size());
        var pkill = first(s, l -> l.equals("pkill -U aether"));
        var lastAct = -1;
        for (var i = 0; i < s.size(); i++) { if (CutoverReadsIT.MUTATING.matcher(s.get(i)).find() && !s.get(i).startsWith("pkill")) { lastAct = i; } }
        if (pkill < 0 || pkill < lastAct) { bad.add("stop: pkill must be the last act (at " + pkill + ", an act at " + lastAct + ")"); }
        if (first(s, l -> l.startsWith("systemctl --user") && (l.contains(" stop ") || l.contains(" disable ") || l.contains(" enable ") || l.contains(" mask "))) >= 0) { bad.add("stop: an act went to aether's user manager (C-BB6-USERUNITS)"); }
        if (first(s, l -> l.equals("systemctl stop bb-co-gc.timer")) > first(s, l -> l.equals("systemctl stop bb-co-gc-run.service"))) { bad.add("stop: a timer must stop before its service"); }
        if (first(r, l -> l.startsWith("systemctl --user") && (l.contains(" stop ") || l.contains(" disable ") || l.contains(" enable ") || l.contains(" start "))) >= 0) { bad.add("rollback: an act went to aether's user manager"); }
        if (first(r, l -> l.equals("systemctl start bb-co-gc-run.service")) > first(r, l -> l.equals("systemctl start bb-co-gc.timer"))) { bad.add("rollback: a service must start before the timer that triggers it"); }
        var v1Ct = first(r, l -> l.startsWith("docker start "));
        var v1Unit = first(r, l -> l.startsWith("systemctl") && l.matches(".* start .*"));
        if (v1Ct < 0 || v1Unit < 0 || v1Ct > v1Unit) { bad.add("rollback: v1 containers (first start at " + v1Ct + ") must start before v1 units (first start at " + v1Unit + ")"); }
        return bad;
    }

    @Test
    void item8_theActOrderIsLoadBearing(@TempDir Path dir) throws Exception {
        assertThat(orderScenario(host(dir, "o0"))).as("original").isEmpty();
        var early = "for n in ${SYS_SET[@]+\"${SYS_SET[@]}\"}; do";
        var pkillFirst = CutoverIT.withMutant("v1-stop", moveBefore("v1-stop", "a10-pkill", early), () -> orderScenario(sneak(dir, "o1")));
        var containersLate = CutoverIT.withMutant("temper-rollback", moveBlockBefore("temper-rollback", "for c in ${CT_SET", "if echo \"$WANT\" | grep -q '^cron-present'"),
                                                  () -> orderScenario(sneak(dir, "o3")));
        assertThat(pkillFirst).as("mutant: pkill before the other acts").isNotEmpty();
        assertThat(containersLate).as("mutant: v1 containers started after the v1 units").isNotEmpty();
    }

    /// act id -> what the final check must print when that act is deleted (each names the unit or fact the act was for)
    static final Map<String, List<String>> QUOTES = new LinkedHashMap<>();
    static {
        QUOTES.put("a1-stop-unit", List.of("unit still on: unit system kiln.service", "unit still on: unit system temper-controller.service", "unit still on: unit system bb-co-gc-run.service"));
        QUOTES.put("a2-disable-unit", List.of("unit still on: unit system kiln.service enabled", "unit still on: unit system temper-controller.service enabled"));
        QUOTES.put("a3-stop-container", List.of("container still on: container kiln-pg running", "container still on: container temper-pg running"));
        QUOTES.put("a4-no-restart", List.of("container still on: container kiln-pg exited always"));
        QUOTES.put("a5-remove-crontab", List.of("crontab still present"));
        QUOTES.put("a6-disable-linger", List.of("linger still on"));
        QUOTES.put("a7-nologin-shell", List.of("shell is /bin/bash"));
        QUOTES.put("a8-lock", List.of("account not locked"));
        QUOTES.put("a8b-expire", List.of("ssh: UsePAM yes and pam_unix account does not check the lock: aether is not expired"));
        QUOTES.put("a9-drop-group", List.of("still in group: docker", "still in group: sudo"));
    }

    static String redOutputWithout(Path dir, String name, List<String> ids) throws Exception {
        var mutated = lines("v1-stop");
        for (var id : ids) { mutated = mutate(mutated, "# act:" + id + "\\s*$"); }
        var finalMutated = mutated;
        return CutoverIT.withMutant("v1-stop", finalMutated, () -> {
            try { return List.of(host(dir, name).script("v1-stop", "--live", CutoverIT.TIP).output()); } catch (Exception e) { throw new IllegalStateException(e); }
        }).get(0);
    }

    static List<String> mutate(List<String> src, String regex) {
        return src.stream().map(l -> Pattern.compile(regex).matcher(l).find() ? ": mutated" : l).toList();
    }

    @Test
    void item8_eachMissedActIsNamedByTheFinalChecksOwnViolation(@TempDir Path dir) throws Exception {
        var failures = new ArrayList<String>();
        var n = 0;
        for (var q : QUOTES.entrySet()) {
            var out = redOutputWithout(dir, "q" + n++, List.of(q.getKey()));
            if (!out.contains("RED: v1 is not fully stopped")) { failures.add(q.getKey() + ": no RED final check: " + out.lines().reduce((a, b) -> b).orElse("")); }
            for (var want : q.getValue()) { if (!out.contains(want)) { failures.add(q.getKey() + ": the RED does not quote \"" + want + "\""); } }
        }
        assertThat(failures).isEmpty();
    }

    @Test
    void item8_theFinalCheckPrintsEveryViolation_notTheFirst(@TempDir Path dir) throws Exception {
        var out = redOutputWithout(dir, "all", List.of("a5-remove-crontab", "a6-disable-linger", "a7-nologin-shell", "a8-lock", "a9-drop-group"));

        assertThat(out).contains("crontab still present", "linger still on", "shell is /bin/bash", "account not locked", "still in group: docker", "still in group: sudo");

        var first = mutate("v1-stop", "^\\s*\\[ -z \"\\$bad\" \\] \\|\\| \\{ echo \"\\$bad\" >&2", "  [ -z \"$bad\" ] || { echo \"$bad\" | head -1 >&2; red \"v1 is not fully stopped\"; }");
        var firstOnly = CutoverIT.withMutant("v1-stop", mutate(mutate(first, "# act:a5-remove-crontab\\s*$"), "# act:a6-disable-linger\\s*$"), () -> {
            try { return List.of(host(dir, "one").script("v1-stop", "--live", CutoverIT.TIP).output()); } catch (Exception e) { throw new IllegalStateException(e); }
        }).get(0);
        assertThat(firstOnly).as("mutant: only the first violation is printed").contains("linger still on").doesNotContain("crontab still present");
    }
}
