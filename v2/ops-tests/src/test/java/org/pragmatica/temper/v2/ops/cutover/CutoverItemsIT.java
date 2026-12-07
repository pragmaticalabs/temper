package org.pragmatica.temper.v2.ops.cutover;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.assertThat;

/// Fix-list B6 round 1 items 3-8 as C-BB-AETHER-HUMAN leaves them (items 1 pkill and 2 group restore are superseded: step 2 runs no pkill and
/// changes no group; item 7 is "the only write under ~aether is the five units' enable links" as an assertion that can go red). Each guard
/// has its mutant here or in [CutoverIT#everyActAndGuard_isLoadBearing].
class CutoverItemsIT {
    static final String RECORD = CutoverIT.RECORD;
    static final String ACTIVE_UNIT = "enabled=enabled\nactive=active\nuser=temper\nexec=/opt/temper/bin\nwd=\n";

    static CutoverIT.Host host(Path dir, String name) throws Exception { return CutoverIT.Host.create(Files.createDirectories(dir.resolve(name)), "$6$salt$hash", CutoverIT.V1_LIST); }

    static CutoverIT.Host stopped(Path dir, String name) throws Exception {
        var h = host(dir, name);
        var stop = h.script("v1-stop", "--live", CutoverIT.TIP);
        assertThat(stop.rc()).as(stop.output()).isZero();
        return h;
    }

    static String tail(CutoverIT.Outcome out) {
        var lines = out.output().lines().filter(l -> !l.startsWith("DRY") && !l.startsWith("act ")).toList();
        return String.join(" | ", lines.subList(Math.max(0, lines.size() - 3), lines.size()));
    }

    // ---- item 3: v2 off (units and containers) before v1 on, v1 containers before v1 units -----------------------------------------

    static void addV2Container(CutoverIT.Host h) throws Exception {
        Files.writeString(h.cut().resolve("v2-units"), Files.readString(h.cut().resolve("v2-units")) + "container temper2-pg\n");
        h.put("fake/containers/temper2-pg", "status=running\npolicy=always\nretries=0\n");
        for (var u : CutoverIT.V2_UNITS) { h.put("fake/units/system/" + u, ACTIVE_UNIT); }
        for (var u : CutoverIT.V2_USER_UNITS) { h.put("fake/units/temper-user/" + u, ACTIVE_UNIT); }
    }

    @Test
    void item3_rollbackStopsV2UnitsAndContainersFirst_thenStartsV1ContainersBeforeV1Units(@TempDir Path dir) throws Exception {
        var h = stopped(dir, "o");
        addV2Container(h);
        var n = h.calls().size();

        var back = h.script("temper-rollback", "--live", CutoverIT.TIP);

        var bad = new ArrayList<String>();
        if (back.rc() != 0) { bad.add("rollback rc " + back.rc() + ": " + tail(back)); }
        if (!h.get("fake/containers/temper2-pg").contains("status=exited")) { bad.add("temper2-pg still running: " + h.get("fake/containers/temper2-pg").replace('\n', ' ')); }
        if (!h.get("fake/containers/temper-pg").contains("status=running")) { bad.add("temper-pg not started"); }
        var calls = h.calls().subList(n, h.calls().size());
        var v2Stop = CutoverIT.first(calls, l -> l.equals("docker stop temper2-pg"));
        var v1Ct = CutoverIT.first(calls, l -> l.startsWith("docker start "));
        var v1Unit = CutoverIT.first(calls, l -> l.startsWith("systemctl") && l.matches(".* start .*"));
        var v2UnitStop = CutoverIT.first(calls, l -> l.startsWith("systemctl stop temperd.service"));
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
        shapes.put("only a /run link (enabled-runtime)", "enabled=enabled-runtime\nactive=active\nuser=root\nexec=/usr/bin/true\nwd=\ntriggers=bb-jdk-update.service\n");
        shapes.put("a persistent link and a /run link", "enabled=enabled\nactive=active\nuser=root\nexec=/usr/bin/true\nwd=\ntriggers=bb-jdk-update.service\nrtlink=yes\n");
        var n = 0;
        for (var s : shapes.entrySet()) {
            var h = host(dir, "u" + n++);
            h.put("fake/units/system/bb-jdk-update.timer", s.getValue());
            var stop = h.script("v1-stop", "--live", CutoverIT.TIP);
            var unit = h.get("fake/units/system/bb-jdk-update.timer");
            if (stop.rc() != 0) { failures.add(s.getKey() + ": v1-stop rc " + stop.rc() + " " + tail(stop)); }
            if (!unit.contains("enabled=disabled") || unit.contains("rtlink=yes")) { failures.add(s.getKey() + ": a link is left: " + unit.replace('\n', ' ')); }
        }
        assertThat(failures).isEmpty();
    }

    // ---- item 5: root trusts only root-owned, non-writable scripts, lib and lists, its own chain included; no PATH, no env path ----------

    static void chmod(Path p, String octal) throws IOException {
        var bits = new StringBuilder();
        for (var c : octal.toCharArray()) { var d = c - '0'; bits.append((d & 4) != 0 ? 'r' : '-').append((d & 2) != 0 ? 'w' : '-').append((d & 1) != 0 ? 'x' : '-'); }
        Files.setPosixFilePermissions(p, java.nio.file.attribute.PosixFilePermissions.fromString(bits.toString()));
    }

    interface Target { Path of(CutoverIT.Host h); }

    /// REFUSE as the contract defines it: exit 1, a REFUSE line, nothing changed, no record unless one was expected, no mutating call after `callsBefore`.
    static List<String> refusedBefore(CutoverIT.Host h, CutoverIT.Outcome out, Map<String, String> before, int callsBefore, boolean recordExpected) throws Exception {
        var bad = new ArrayList<String>();
        if (out.rc() != 1 || !out.output().contains("REFUSE")) { bad.add("exit " + out.rc() + ", wanted REFUSE: " + tail(out)); return bad; }
        if (h.has(RECORD) != recordExpected) { bad.add(recordExpected ? "the record is gone" : "a record was written"); }
        if (!h.snapshot().equals(before)) { bad.add("the host changed"); }
        h.calls().subList(callsBefore, h.calls().size()).stream().filter(l -> CutoverIT.MUTATING.matcher(l).find()).forEach(c -> bad.add("a mutating call ran: " + c));
        return bad;
    }

    static final Map<String, Object[]> UNTRUSTED = new LinkedHashMap<>();
    static {
        UNTRUSTED.put("v1-units group-writable", new Object[] {(Target) h -> h.cut().resolve("v1-units"), "664"});
        UNTRUSTED.put("cutover-lib.sh world-writable", new Object[] {(Target) h -> h.cut().resolve("cutover-lib.sh"), "666"});
        UNTRUSTED.put("the calling script group-writable", new Object[] {(Target) h -> h.cut().resolve("SCRIPT"), "775"});
        UNTRUSTED.put("the script directory group-writable", new Object[] {(Target) h -> h.cut(), "775"});
        UNTRUSTED.put("the ops directory above the scripts group-writable", new Object[] {(Target) h -> h.dir().resolve("ops"), "775"});
        UNTRUSTED.put("root-io itself group-writable", new Object[] {(Target) h -> h.dir().resolve("ops/lib/root-io"), "775"});
        UNTRUSTED.put("the lib directory group-writable", new Object[] {(Target) h -> h.dir().resolve("ops/lib"), "775"});
    }

    static Path resolveTarget(CutoverIT.Host h, Target t, String script) {
        var p = t.of(h);
        return p.getFileName().toString().equals("SCRIPT") ? p.resolveSibling(script) : p;
    }

    @Test
    void item5_rootRefusesToRunUntrustedScriptsLibOrLists_v1Stop(@TempDir Path dir) throws Exception {
        var failures = new ArrayList<String>();
        var n = 0;
        for (var e : UNTRUSTED.entrySet()) {
            var h = host(dir, "t" + n++);
            var target = resolveTarget(h, (Target) e.getValue()[0], "v1-stop");
            chmod(target, (String) e.getValue()[1]);
            var before = h.snapshot();
            refusedBefore(h, h.script("v1-stop", "--live", CutoverIT.TIP), before, 0, false).forEach(v -> failures.add(e.getKey() + ": " + v));
        }
        assertThat(failures).isEmpty();
    }

    @Test
    void item5_rootRefusesToRunUntrustedScriptsLibOrLists_rollback(@TempDir Path dir) throws Exception {
        var failures = new ArrayList<String>();
        var n = 0;
        for (var e : UNTRUSTED.entrySet()) {
            var h = stopped(dir, "r" + n++);
            var after = h.snapshot();
            var calls = h.calls().size();
            chmod(resolveTarget(h, (Target) e.getValue()[0], "temper-rollback"), (String) e.getValue()[1]);
            refusedBefore(h, h.script("temper-rollback", "--live", CutoverIT.TIP), after, calls, true).forEach(v -> failures.add(e.getKey() + ": " + v));
        }
        assertThat(failures).isEmpty();
    }

    @Test
    void item5_aMissingRootIo_refuses_andARootIoOnPathIsNeverRun(@TempDir Path dir) throws Exception {
        var h = host(dir, "m");
        Files.writeString(h.dir().resolve("bin/root-io"), "#!/bin/sh\necho ran >> \"" + h.dir().resolve("evil-marker") + "\"\nexit 0\n");
        chmod(h.dir().resolve("bin/root-io"), "755");
        var run = h.script("v1-stop", "--live", CutoverIT.TIP);
        assertThat(run.rc()).as("a root-io on PATH changes nothing about a normal run: " + run.output()).isZero();
        assertThat(h.dir().resolve("evil-marker")).as("the PATH root-io was never run").doesNotExist();

        var gone = host(dir, "g");
        Files.delete(gone.dir().resolve("ops/lib/root-io"));
        Files.writeString(gone.dir().resolve("bin/root-io"), "#!/bin/sh\nexit 0\n");
        var before = gone.snapshot();
        var out = gone.script("v1-stop", "--live", CutoverIT.TIP);
        assertThat(out.rc()).as("no ../lib/root-io: REFUSE, never a fallback to PATH: " + out.output()).isEqualTo(1);
        assertThat(gone.snapshot()).isEqualTo(before);
    }

    static List<String> envScenario(CutoverIT.Host h) throws Exception {
        var evil = Files.writeString(h.dir().resolve("evil-units"), "system ssh.service\nsystem cron.service\n");
        var env = new LinkedHashMap<String, String>();
        for (var k : List.of("HERE", "LIST", "V2", "V1_UNITS", "V2_UNITS", "CUT", "CUTOVER_LIST", "CUTOVER_LIB", "CUTOVER_V1_UNITS", "CUTOVER_DIR", "ROOT_IO")) { env.put(k, evil.toString()); }
        var stop = h.run(List.of("bash", h.cut().resolve("v1-stop").toString(), "--live", CutoverIT.TIP), env);
        var bad = new ArrayList<String>();
        if (stop.rc() != 0) { bad.add("v1-stop rc " + stop.rc() + ": " + tail(stop)); }
        bad.addAll(CutoverIT.stoppedViolations(h));
        if (h.get("fake/units/system/ssh.service").contains("inactive")) { bad.add("ssh.service was stopped"); }
        return bad;
    }

    static List<String> mutate(String script, String from, String to) throws IOException {
        var lines = new ArrayList<String>();
        var changed = 0;
        for (var l : Files.readAllLines(CutoverIT.CUT.resolve(script))) {
            if (l.contains(from)) { lines.add(l.replace(from, to)); changed++; } else { lines.add(l); }
        }
        assertThat(changed).as("mutation " + from + " in " + script).isGreaterThan(0);
        return lines;
    }

    @Test
    void item5_aPathInTheEnvironmentDoesNotChooseTheList_guardWithItsOwnMutant(@TempDir Path dir) throws Exception {
        assertThat(envScenario(host(dir, "e0"))).as("original: green by design, the script names its list itself").isEmpty();
        var mutant = CutoverIT.withMutant("v1-stop", mutate("v1-stop", "\"$HERE/v1-units\"", "\"${V1_UNITS:-$HERE/v1-units}\""), () -> envScenario(host(dir, "e1")));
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

    /// The record's owner is root-io's walk (every component owned by the trusted uid). A test cannot give a file another owner without root, so the
    /// trusted uid is moved instead: every component then belongs to someone else than the trusted owner, and the rollback must refuse and change nothing.
    @Test
    void item6_aRecordNotOwnedByTheTrustedUid_isNotTrusted(@TempDir Path dir) throws Exception {
        var h = stopped(dir, "o");
        var after = h.snapshot();
        var calls = h.calls().size();
        var wrong = String.valueOf(Integer.parseInt(String.valueOf(Files.getAttribute(h.dir(), "unix:uid"))) + 1);

        var out = h.scriptWith("temper-rollback", Map.of("CUTOVER_SEAM_UID", wrong), "--live", CutoverIT.TIP);

        assertThat(out.rc()).as(out.output()).isEqualTo(1);
        assertThat(out.output()).contains("REFUSE").contains("owner");
        assertThat(h.snapshot()).isEqualTo(after);
        assertThat(h.calls().subList(calls, h.calls().size()).stream().filter(l -> CutoverIT.MUTATING.matcher(l).find())).isEmpty();
    }

    @Test
    void item6_aRestartingOrPausedContainerIsStoppedAndRecorded(@TempDir Path dir) throws Exception {
        var failures = new ArrayList<String>();
        var n = 0;
        for (var state : List.of("restarting", "paused")) {
            var h = host(dir, "s" + n++);
            h.put("fake/containers/kiln-pg", "status=" + state + "\npolicy=always\nretries=0\n");
            var stop = h.script("v1-stop", "--live", CutoverIT.TIP);
            if (stop.rc() != 0) { failures.add(state + ": v1-stop rc " + stop.rc() + " " + tail(stop)); continue; }
            if (!h.get("fake/containers/kiln-pg").equals("status=exited\npolicy=no\nretries=0\n")) { failures.add(state + ": after step 2: " + h.get("fake/containers/kiln-pg").replace('\n', ' ')); }
            if (!h.get(RECORD).contains("container kiln-pg " + state + " always")) { failures.add(state + ": the record does not say it was " + state); }
            var back = h.script("temper-rollback", "--live", CutoverIT.TIP);
            var c = h.get("fake/containers/kiln-pg");
            if (back.rc() != 0 || c.contains("status=exited") || !c.contains("policy=always")) { failures.add(state + ": rollback rc " + back.rc() + ", container " + c.replace('\n', ' ')); }
        }
        assertThat(failures).isEmpty();
    }

    // ---- item 7: "nothing else under ~aether" and "temper-pg is not removed" are assertions that can go red --------------------------------

    /// What step 2 changed under ~aether beyond the five links: the checksum of everything else, and any new file.
    static List<String> homeViolations(CutoverIT.Host h, Map<String, String> before) throws Exception {
        var bad = new ArrayList<String>();
        var after = h.checksums("home/aether");
        after.forEach((k, v) -> { if (!v.equals(before.get(k))) { bad.add("changed or new under ~aether: " + k); } });
        new TreeSet<>(before.keySet()).stream().filter(k -> !after.containsKey(k) && !CutoverIT.LINKS.contains(k)).forEach(k -> bad.add("removed from ~aether: " + k));
        return bad;
    }

    static List<String> homeScenario(CutoverIT.Host h) throws Exception {
        var before = h.checksums("home/aether");
        var stop = h.script("v1-stop", "--live", CutoverIT.TIP);
        var bad = new ArrayList<String>();
        if (stop.rc() != 0) { bad.add("v1-stop rc " + stop.rc() + " " + tail(stop)); }
        bad.addAll(homeViolations(h, before));
        return bad;
    }

    static List<String> containerScenario(CutoverIT.Host h) throws Exception {
        var stop = h.script("v1-stop", "--live", CutoverIT.TIP);
        var bad = new ArrayList<String>();
        if (stop.rc() != 0) { bad.add("v1-stop rc " + stop.rc() + " " + tail(stop)); }
        if (!h.has("fake/containers/temper-pg")) { bad.add("temper-pg was removed"); }
        if (h.calls().stream().anyMatch(l -> l.startsWith("docker rm"))) { bad.add("docker rm ran"); }
        return bad;
    }

    @Test
    void item7_theHomeAndContainerAssertionsCanGoRed(@TempDir Path dir) throws Exception {
        assertThat(homeScenario(host(dir, "h0"))).as("original").isEmpty();
        assertThat(containerScenario(host(dir, "c0"))).as("original").isEmpty();
        var stray = new ArrayList<>(Files.readAllLines(CutoverIT.CUT.resolve("v1-stop")));
        stray.add("act x99-stray sh -c ': > \"$CUTOVER_ROOT/home/aether/.stray\"'");
        var edit = new ArrayList<>(stray);
        edit.add("act x98-edit sh -c 'echo x >> \"$CUTOVER_ROOT/home/aether/.bashrc\"'");
        var rm = new ArrayList<>(Files.readAllLines(CutoverIT.CUT.resolve("v1-stop")));
        rm.add("act x97-rm docker rm -f temper-pg");

        var newFile = CutoverIT.withMutant("v1-stop", stray, () -> homeScenario(host(dir, "h1")));
        var edited = CutoverIT.withMutant("v1-stop", edit, () -> homeScenario(host(dir, "h2")));
        var removed = CutoverIT.withMutant("v1-stop", rm, () -> containerScenario(host(dir, "c1")));

        assertThat(newFile).as("a new file under ~aether turns the checksum red").anyMatch(v -> v.contains(".stray"));
        assertThat(edited).as("an edited file under ~aether turns the checksum red").anyMatch(v -> v.contains(".bashrc"));
        assertThat(removed).as("a removed container turns the assertion red").anyMatch(v -> v.contains("temper-pg was removed"));
    }

    // ---- item 8: the final check prints every violation, and each missed act is named by its own unit ----------------------------------

    @Test
    void item8_theFinalCheckPrintsEveryViolation_andEachMissedUnitIsNamedByItsOwnViolation(@TempDir Path dir) throws Exception {
        var all = host(dir, "all");
        all.put("fake/no-stop", "");
        var out = all.script("v1-stop", "--live", CutoverIT.TIP);
        assertThat(out.rc()).as(out.output()).isEqualTo(2);
        for (var u : List.of("kiln.service", "temper-controller.service", "bb-co-gc.timer", "bb-co-gc-pressure.timer", "temper-alarm.timer", "bb-jdk-update.timer")) {
            assertThat(out.output()).as("every violation, not the first: " + u).contains("unit still on: unit ").contains(u);
        }
        var n = 0;
        for (var u : List.of("kiln.service", "bb-jdk-update.timer")) {
            var one = host(dir, "one" + n++);
            one.put("fake/no-stop", u + "\n");
            var o = one.script("v1-stop", "--live", CutoverIT.TIP);
            assertThat(o.rc()).isEqualTo(2);
            assertThat(o.output().lines().filter(l -> l.startsWith("unit still on")).toList()).as("only " + u + " is still on").hasSize(1).allMatch(l -> l.contains(u));
        }
    }
}
