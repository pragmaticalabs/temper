package org.pragmatica.temper.v2.ops.cutover;

import org.pragmatica.temper.v2.ops.HermeticProcess;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// `ops/v2/cutover/v1-stop` (bigbang-plan section 3 step 2) and `temper-rollback`, its inverse, as C-BB-AETHER-HUMAN rules them: aether is the
/// owner's own login account, step 2 stops and disables only v1 (aether's user units kiln.service, temper-controller.service, bb-co-gc.timer,
/// bb-co-gc-pressure.timer, temper-alarm.timer; the system bb-jdk-update.timer; the containers kiln-pg and temper-pg) and changes nothing of the
/// account. The scripts run over a fake root with fake host tools, every read through the real `ops/v2/lib/root-io` under its test seam.
///
/// What the tests pin: (1) step 2 changes nothing of the account (shell, lock, expiry, linger, groups, crontab, keys; no process but v1's dies);
/// (2) it stops and disables exactly the ruling's list, nothing else; (3) the only write under ~aether is the five units' enable links;
/// (4) the rollback restores exactly those links, units and containers, v2 stopped first; (5) the final check proves no v1 unit active or
/// enabled and no process running from v1's directories, and does NOT prove that no aether process runs; (6) every act and guard tagged
/// `# act:<id>` / `# guard:<id>` in the scripts is load-bearing ([#everyActAndGuard_isLoadBearing]).
class CutoverIT {
    static final Path CUT = Path.of("..", "..", "ops", "v2", "cutover").toAbsolutePath().normalize();
    static final Path LIB = CUT.resolveSibling("lib").resolve("root-io");
    /// The fake host tools and the fake root's builder: test fixtures, not root-run scripts, so they live outside ops/v2 (the root-io gate scans that tree).
    static final Path FAKES = Path.of("src", "test", "resources", "cutover-fakes").toAbsolutePath().normalize();
    private static final List<String> TOOLS = List.of("ps", "id", "getent", "chage", "stat", "systemctl", "loginctl", "usermod", "passwd", "gpasswd", "pkill", "pgrep", "crontab",
                                                      "at", "atq", "atrm", "docker", "sshd");
    /// The ruling's stop list, as the shipped list names it.
    static final List<String> V1_LIST = List.of("user kiln.service", "user temper-controller.service", "user bb-co-gc.timer", "user bb-co-gc-pressure.timer",
                                                "user temper-alarm.timer", "system bb-jdk-update.timer", "container kiln-pg", "container temper-pg");
    static final List<String> USER_UNITS = List.of("kiln.service", "temper-controller.service", "bb-co-gc.timer", "bb-co-gc-pressure.timer", "temper-alarm.timer");
    static final List<String> V2_UNITS = List.of("temperd.service");
    /// The agent is a USER unit of uid temper (design 0), reached through that uid's own manager; the fake keeps it under fake/units/temper-user.
    static final List<String> V2_USER_UNITS = List.of("temper-agent.service");
    static final String ACTIVE_V2_UNIT = "enabled=enabled\nactive=active\nuser=temper\nexec=/usr/local/bin/temperd\nwd=\ntriggers=\n";
    static final String RECORD = "var/lib/temper-cutover/v1-record";
    static final String TIP = "abc1234";

    record Outcome(int rc, String output) {}

    /// One fake bigboy under `dir`: ops/cutover (a copy of the scripts, mutable), ops/lib/root-io, the fake tools' bin, the root, the call log.
    record Host(Path dir, String hash) {
        Path root() { return dir.resolve("root"); }
        Path cut() { return dir.resolve("ops/cutover"); }
        Path log() { return dir.resolve("calls.log"); }

        static Host create(Path dir, String hash, List<String> list) throws Exception {
            var host = new Host(dir, hash);
            var bin = Files.createDirectories(dir.resolve("bin"));
            for (var tool : TOOLS) { copyExec(FAKES.resolve("fake-tool"), bin.resolve(tool)); }
            Files.createDirectories(host.cut());
            Files.createDirectories(dir.resolve("ops/lib"));
            copyExec(LIB, dir.resolve("ops/lib/root-io"));
            try (Stream<Path> files = Files.list(CUT)) {
                for (var f : (Iterable<Path>) files.filter(Files::isRegularFile)::iterator) { copyExec(f, host.cut().resolve(f.getFileName())); }
            }
            var mutant = MUTANT.get();
            if (mutant != null) { Files.writeString(host.cut().resolve(mutant[0]), mutant[1]); }
            Files.write(host.cut().resolve("v1-units"), list);
            Files.createFile(host.log());
            var made = host.run(List.of("bash", FAKES.resolve("make-root").toString(), host.root().toString()), Map.of("HASH", hash));
            assertThat(made.rc()).as(made.output()).isZero();
            var perm = host.run(List.of("chmod", "-R", "go-w", dir.toString()), Map.of());
            assertThat(perm.rc()).as(perm.output()).isZero();
            return host;
        }

        Outcome script(String name, String... args) throws Exception { return scriptWith(name, Map.of(), args); }

        Outcome scriptWith(String name, Map<String, String> env, String... args) throws Exception {
            var cmd = new ArrayList<String>(List.of("bash", cut().resolve(name).toString()));
            cmd.addAll(List.of(args));
            return run(cmd, env);
        }

        Outcome run(List<String> cmd, Map<String, String> env) throws Exception {
            var builder = HermeticProcess.cleared(HermeticProcess.builder(cmd));
            var e = builder.environment();
            e.put("HOME", dir.toString());
            e.put("PATH", dir.resolve("bin") + ":/usr/bin:/bin");
            e.put("FAKE_ROOT", root().toString());
            e.put("FAKE_LOG", log().toString());
            e.put("CUTOVER_ANCHOR", dir.toString());
            e.put("CUTOVER_SEAM_UID", String.valueOf(Files.getAttribute(dir, "unix:uid")));
            e.put("CUTOVER_ROOT", root().toString());
            e.put("CUTOVER_BIN", dir.resolve("bin").toString());
            e.put("CUTOVER_WAIT", "0");
            e.putAll(env);
            builder.redirectErrorStream(true);
            var process = builder.start();
            var output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertThat(process.waitFor(120, TimeUnit.SECONDS)).as(output).isTrue();
            return new Outcome(process.exitValue(), output);
        }

        void put(String relative, String content) throws IOException {
            var f = root().resolve(relative);
            Files.createDirectories(f.getParent());
            Files.writeString(f, content);
        }

        String get(String relative) throws IOException { return Files.readString(root().resolve(relative)); }

        boolean has(String relative) { return Files.exists(root().resolve(relative)); }

        /// Every file and directory of the root as path -> content, except what a rollback cannot restore (killed processes), the record
        /// itself, and the v2 units (they are installed after step 2 and are asserted separately).
        Map<String, String> snapshot() throws IOException {
            var out = new TreeMap<String, String>();
            try (Stream<Path> walk = Files.walk(root())) {
                for (var p : (Iterable<Path>) walk::iterator) {
                    var rel = root().relativize(p).toString();
                    if (rel.isEmpty() || rel.startsWith("var/lib/temper-cutover") || rel.equals("fake/procs") || rel.equals("fake/um-pending")
                        || V2_UNITS.stream().anyMatch(u -> rel.equals("fake/units/system/" + u))
                        || rel.equals("fake/units/temper-user")
                        || V2_USER_UNITS.stream().anyMatch(u -> rel.equals("fake/units/temper-user/" + u))) { continue; }
                    out.put(rel, Files.isDirectory(p) ? "<dir>" : Files.readString(p));
                }
            }
            return out;
        }

        List<String> calls() throws IOException { return Files.readAllLines(log()); }

        /// A fault for `tool`: it exits 1 with `message` when its arguments contain every `&`-separated part of `pattern`.
        void fail(String tool, String pattern, String message) throws IOException {
            var f = root().resolve("fake/fail/" + tool);
            Files.createDirectories(f.getParent());
            Files.writeString(f, pattern + "|" + message + "|1\n", java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        }

        /// A sha-256 per file under `relative` (path -> digest), the checksum of a tree that must stay untouched.
        Map<String, String> checksums(String relative) throws Exception {
            var out = new TreeMap<String, String>();
            try (Stream<Path> walk = Files.walk(root().resolve(relative))) {
                for (var p : (Iterable<Path>) walk::iterator) {
                    var rel = root().relativize(p).toString();
                    if (Files.isDirectory(p)) { out.put(rel, "<dir>"); continue; }
                    var d = java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(p));
                    out.put(rel, java.util.HexFormat.of().formatHex(d));
                }
            }
            return out;
        }
    }

    static void copyExec(Path from, Path to) throws IOException {
        Files.copy(from, to);
        Files.setPosixFilePermissions(to, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    /// The acts a script may make on the host: a line of the call log that changes something.
    static final Pattern MUTATING = Pattern.compile("^(usermod|passwd -[dl]|gpasswd|pkill|loginctl (disable|enable|terminate)|crontab .*-r\\b|atrm|chage|"
                                                    + "systemctl .*\\b(stop|start|disable|enable|mask)\\b|docker (stop|start|update|rm|pause|unpause))");
    /// What the ruling forbids step 2 and the rollback to run at all.
    static final Pattern ACCOUNT_TOOLS = Pattern.compile("^(usermod|passwd|gpasswd|pkill|pgrep|loginctl|crontab|atrm|atq|at|chage|sshd)\\b");

    static List<String> mutatingCalls(Host h) throws IOException { return h.calls().stream().filter(l -> MUTATING.matcher(l).find()).toList(); }

    /// The five units' enable links under ~aether (relative to the fake root).
    static final List<String> LINKS = List.of("home/aether/.config/systemd/user/default.target.wants/kiln.service",
                                              "home/aether/.config/systemd/user/default.target.wants/temper-controller.service",
                                              "home/aether/.config/systemd/user/timers.target.wants/bb-co-gc.timer",
                                              "home/aether/.config/systemd/user/timers.target.wants/bb-co-gc-pressure.timer",
                                              "home/aether/.config/systemd/user/timers.target.wants/temper-alarm.timer");

    /// What a correct v1-stop leaves of v1: every line is a violation naming what is still on.
    static List<String> stoppedViolations(Host h) throws IOException {
        var bad = new ArrayList<String>();
        for (var u : USER_UNITS) { offViolations(h, "user/" + u, bad); }
        offViolations(h, "system/bb-jdk-update.timer", bad);
        for (var c : List.of("kiln-pg", "temper-pg")) {
            if (!h.get("fake/containers/" + c).equals("status=exited\npolicy=no\nretries=0\n")) { bad.add("container " + c + ": " + h.get("fake/containers/" + c).replace('\n', ' ').trim()); }
        }
        return bad;
    }

    private static void offViolations(Host h, String unit, List<String> bad) throws IOException {
        var s = h.get("fake/units/" + unit);
        if (!s.contains("active=inactive")) { bad.add(unit + " still active"); }
        if (!s.contains("enabled=disabled")) { bad.add(unit + " still enabled"); }
    }

    /// What step 2 must leave exactly as it was: the account, the owner's other units and containers, the owner's shell.
    static List<String> keptViolations(Host h, Map<String, String> before) throws IOException {
        var bad = new ArrayList<String>();
        var now = h.snapshot();
        for (var k : before.keySet()) {
            var stays = k.startsWith("etc/") || k.startsWith("var/lib/systemd/linger") || k.startsWith("var/spool/") || k.startsWith("home/aether/.ssh") || k.equals("home/aether/.bashrc")
                        || k.equals("fake/units/user/desktop-sync.service") || k.equals("fake/units/system/aether-thing.service") || k.equals("fake/units/system/ssh.service")
                        || k.equals("fake/units/system/cron.service") || k.equals("fake/containers/grafana") || k.endsWith("default.target.wants/desktop-sync.service");
            if (stays && !before.get(k).equals(now.get(k))) { bad.add("changed: " + k); }
        }
        if (!h.has("fake/procs") || !h.get("fake/procs").contains("4001 aether /usr/bin/bash --login")) { bad.add("the owner's shell process is gone"); }
        mutatingCalls(h).stream().filter(l -> l.startsWith("usermod") || l.startsWith("passwd") || l.startsWith("gpasswd") || l.startsWith("pkill") || l.startsWith("loginctl")
                                              || l.startsWith("crontab") || l.startsWith("atrm") || l.startsWith("chage")).forEach(l -> bad.add("an account act ran: " + l));
        h.calls().stream().filter(l -> l.startsWith("usermod") || l.startsWith("gpasswd") || l.startsWith("pkill") || l.startsWith("loginctl") || l.startsWith("crontab")).forEach(l -> bad.add("an account tool was called: " + l));
        return bad;
    }

    /// Adds v2 (two units, a container) as installed after step 2.
    static void installV2(Host h) throws IOException {
        for (var u : V2_UNITS) { h.put("fake/units/system/" + u, ACTIVE_V2_UNIT); }
        for (var u : V2_USER_UNITS) { h.put("fake/units/temper-user/" + u, ACTIVE_V2_UNIT); }
        h.put("fake/containers/temper2-pg", "status=running\npolicy=always\nretries=0\n");
    }

    /// The whole story: v1-stop live, v2 running, temper-rollback live. Violations are what a correct pair of scripts never produces.
    static List<String> story(Host h) throws Exception {
        var bad = new ArrayList<String>();
        var before = h.snapshot();
        var stop = h.script("v1-stop", "--live", TIP);
        if (stop.rc() != 0) { return List.of("v1-stop rc " + stop.rc() + ": " + stop.output().lines().filter(l -> l.startsWith("REFUSE") || l.startsWith("RED") || l.contains("still")).toList()); }
        bad.addAll(stoppedViolations(h));
        bad.addAll(keptViolations(h, before));
        installV2(h);
        var back = h.script("temper-rollback", "--live", TIP);
        if (back.rc() != 0) { bad.add("temper-rollback rc " + back.rc() + ": " + back.output().lines().filter(l -> l.startsWith("REFUSE") || l.startsWith("RED") || l.startsWith("<") || l.startsWith(">")).toList()); return bad; }
        var after = h.snapshot();
        for (var k : new TreeSet<>(before.keySet())) {
            if (!k.equals("fake/containers/temper2-pg") && !before.get(k).equals(after.get(k))) { bad.add("not restored: " + k + " (" + before.get(k).replace('\n', ' ') + " -> " + String.valueOf(after.get(k)).replace('\n', ' ') + ")"); }
        }
        for (var k : after.keySet()) { if (!before.containsKey(k) && !k.equals("fake/containers/temper2-pg")) { bad.add("left behind: " + k); } }
        if (!h.get("fake/containers/temper2-pg").contains("status=exited")) { bad.add("temper2-pg still running after the rollback"); }
        for (var u : V2_UNITS) { if (!h.get("fake/units/system/" + u).contains("active=inactive")) { bad.add(u + " still active after the rollback"); } }
        for (var u : V2_USER_UNITS) {
            var f = h.get("fake/units/temper-user/" + u);
            if (!f.contains("active=inactive")) { bad.add(u + " (user unit of temper) still active after the rollback"); }
            if (!f.contains("enabled=disabled")) { bad.add(u + " (user unit of temper) still enabled after the rollback"); }
        }
        return bad;
    }

    static Host fresh(Path dir) throws Exception { return Host.create(dir, "$6$salt$hash", V1_LIST); }

    @Test
    void step2_changesNothingOfTheAetherAccount_andKillsNoProcessOfTheOwner(@TempDir Path dir) throws Exception {
        var h = fresh(dir);
        var before = h.snapshot();

        var out = h.script("v1-stop", "--live", TIP);

        assertThat(out.rc()).as(out.output()).isZero();
        assertThat(keptViolations(h, before)).as("the account, the owner's own units and the owner's shell stay: shell, lock, expiry, linger, groups, crontab, keys, processes").isEmpty();
    }

    @Test
    void step2_stopsAndDisablesExactlyTheRulingsList_andNothingElse(@TempDir Path dir) throws Exception {
        var h = fresh(dir);

        var out = h.script("v1-stop", "--live", TIP);

        assertThat(out.rc()).as(out.output()).isZero();
        assertThat(stoppedViolations(h)).as("every listed unit and container is off").isEmpty();
        var acted = new TreeSet<String>();
        for (var l : mutatingCalls(h)) {
            var m = Pattern.compile("^(?:systemctl .*\\b(?:stop|disable)(?: --runtime)? (\\S+)|docker (?:stop|update --restart=no) (\\S+))$").matcher(l);
            assertThat(m.find()).as("an act outside stop/disable of the list: " + l).isTrue();
            acted.add(m.group(1) != null ? m.group(1) : m.group(2));
        }
        assertThat(acted).as("exactly the ruling's list").containsExactlyInAnyOrder("kiln.service", "temper-controller.service", "bb-co-gc.timer", "bb-co-gc-pressure.timer",
                                                                                    "temper-alarm.timer", "bb-jdk-update.timer", "kiln-pg", "temper-pg");
        assertThat(h.get("fake/containers/grafana")).isEqualTo("status=running\npolicy=always\nretries=0\n");
        assertThat(h.get("fake/units/user/desktop-sync.service")).contains("active=active");
        assertThat(h.get("fake/units/system/aether-thing.service")).as("a system unit running as aether that is not v1's is left alone").contains("active=active");
    }

    @Test
    void theOnlyWriteUnderAether_isTheFiveUnitsEnableLinks(@TempDir Path dir) throws Exception {
        var h = fresh(dir);
        var before = h.checksums("home/aether");

        var out = h.script("v1-stop", "--live", TIP);

        assertThat(out.rc()).as(out.output()).isZero();
        var after = h.checksums("home/aether");
        var removed = new TreeSet<>(before.keySet()); removed.removeAll(after.keySet());
        assertThat(removed).as("the five enable links are gone and nothing else under ~aether").containsExactlyInAnyOrderElementsOf(LINKS.stream().map(String::toString).toList());
        after.forEach((k, v) -> assertThat(before.get(k)).as("changed or new under ~aether: " + k).isEqualTo(v));
    }

    @Test
    void rollback_restoresExactlyThoseLinksUnitsAndContainers_v2StoppedFirst(@TempDir Path dir) throws Exception {
        var h = fresh(dir);

        assertThat(story(h)).as("v1-stop then temper-rollback leaves the recorded state byte-identical").isEmpty();

        var calls = h.calls();
        var firstV2Stop = first(calls, l -> l.contains("stop") && (l.contains("temperd") || l.contains("temper2-pg")));
        var firstV1Start = first(calls, l -> (l.startsWith("docker start") || (l.startsWith("systemctl") && l.contains(" start "))) && !l.contains("temper2"));
        assertThat(firstV2Stop).as("v2 is stopped").isNotNegative();
        assertThat(firstV2Stop).as("v2 units and containers are stopped before any v1 act of the rollback").isLessThan(firstV1Start);
        assertThat(h.get(RECORD)).as("rolled back: the record is a tombstone, a second rollback finds no record").doesNotContain("unit ").startsWith("#");
        try (var archive = Files.list(h.root().resolve("var/lib/temper-cutover"))) {
            assertThat(archive.map(p -> p.getFileName().toString()).filter(n -> n.startsWith("v1-record.rolled-back.")).count()).as("the archived record").isEqualTo(1);
        }
        assertThat(h.script("temper-rollback", "--live", TIP).rc()).as("a rolled-back record is no record").isEqualTo(1);
    }

    static int first(List<String> calls, java.util.function.Predicate<String> p) {
        for (int i = 0; i < calls.size(); i++) { if (p.test(calls.get(i))) { return i; } }
        return -1;
    }

    @Test
    void finalCheck_isRedForAV1Unit_orAProcessFromV1sDirectories_butNotForAnOwnerProcess(@TempDir Path dir) throws Exception {
        var unit = fresh(Files.createDirectories(dir.resolve("a")));
        unit.put("fake/no-stop", "kiln.service\n");
        var u = unit.script("v1-stop", "--live", TIP);
        assertThat(u.rc()).as(u.output()).isEqualTo(2);
        assertThat(u.output()).as("RED names the unit that is still on").contains("kiln.service").contains("RED");

        var proc = Host.create(java.nio.file.Files.createDirectories(dir.resolve("b")), "$6$salt$hash", V1_LIST);
        proc.put("fake/procs", proc.get("fake/procs") + "4009 aether /home/aether/kiln/worker --detached\n");
        var p = proc.script("v1-stop", "--live", TIP);
        assertThat(p.rc()).as(p.output()).isEqualTo(2);
        assertThat(p.output()).as("RED names the process from v1's directory").contains("4009").contains("RED");

        var owner = Host.create(java.nio.file.Files.createDirectories(dir.resolve("c")), "$6$salt$hash", V1_LIST);
        owner.put("fake/procs", owner.get("fake/procs") + "4010 aether /usr/bin/vim notes.txt\n");
        var o = owner.script("v1-stop", "--live", TIP);
        assertThat(o.rc()).as("the check does NOT prove that no process runs as aether: " + o.output()).isZero();
        assertThat(owner.get("fake/procs")).contains("4010 aether /usr/bin/vim notes.txt");
    }

    @Test
    void dryRun_isTheDefault_changesNothing_andNamesEveryAct(@TempDir Path dir) throws Exception {
        var h = fresh(dir);
        var before = h.snapshot();

        var out = h.script("v1-stop");

        assertThat(out.rc()).as(out.output()).isZero();
        assertThat(h.snapshot()).as("DRY changes nothing").isEqualTo(before);
        assertThat(mutatingCalls(h)).isEmpty();
        assertThat(h.has(RECORD)).isFalse();
        for (var id : List.of("a1-stop-unit", "a2-disable-unit", "a2b-disable-runtime", "a3-stop-container", "a4-no-restart")) { assertThat(out.output()).contains("DRY " + id); }
        assertThat(out.output()).doesNotContain("usermod").doesNotContain("pkill").doesNotContain("gpasswd").doesNotContain("linger");
        assertThat(out.output()).contains("rollback: ");
    }

    @Test
    void v1Stop_writesARootOnlyRecord_andPrintsTheRollbackLine(@TempDir Path dir) throws Exception {
        var h = fresh(dir);

        var out = h.script("v1-stop", "--live", TIP);

        assertThat(out.rc()).as(out.output()).isZero();
        assertThat(out.output()).contains("rollback: ").contains("temper-rollback --live " + TIP);
        assertThat(java.nio.file.Files.getPosixFilePermissions(h.root().resolve(RECORD))).isEqualTo(PosixFilePermissions.fromString("rw-------"));
        assertThat(java.nio.file.Files.getPosixFilePermissions(h.root().resolve("var/lib/temper-cutover"))).isEqualTo(PosixFilePermissions.fromString("rwx------"));
        assertThat(h.get(RECORD)).contains("unit user kiln.service enabled active").contains("unit system bb-jdk-update.timer enabled active")
                                 .contains("container kiln-pg running always").contains("container temper-pg running unless-stopped").doesNotContain("shell").doesNotContain("lock ");
    }

    @Test
    void aGlobInTheList_aSecondV1Stop_anUnverifiedLine_andABadTip_refuse(@TempDir Path dir) throws Exception {
        var globList = new ArrayList<>(V1_LIST); globList.add("system bb-*");
        var g = Host.create(java.nio.file.Files.createDirectories(dir.resolve("g")), "$6$salt$hash", globList);
        var gb = g.snapshot();
        var go = g.script("v1-stop", "--live", TIP);
        assertThat(go.rc()).as("a glob would stop what the ruling does not list: " + go.output()).isEqualTo(1);
        assertThat(g.snapshot()).isEqualTo(gb);

        var h = fresh(java.nio.file.Files.createDirectories(dir.resolve("h")));
        assertThat(h.script("v1-stop", "--live", TIP).rc()).isZero();
        var rec = h.get(RECORD);
        var second = h.script("v1-stop", "--live", TIP);
        assertThat(second.rc()).as(second.output()).isEqualTo(1);
        assertThat(second.output()).contains("record already exists");
        assertThat(h.get(RECORD)).as("the true prior state is not overwritten").isEqualTo(rec);

        var unv = Host.create(java.nio.file.Files.createDirectories(dir.resolve("u")), "$6$salt$hash", Stream.concat(V1_LIST.stream(), Stream.of("system x.service # unverified")).toList());
        assertThat(unv.script("v1-stop", "--live", TIP).rc()).isEqualTo(1);
        assertThat(h.script("v1-stop", "--live", "not-a-sha").rc()).isEqualTo(1);
        assertThat(h.script("v1-stop", "--live").rc()).isEqualTo(1);
        assertThat(h.script("v1-stop", "--now").rc()).isEqualTo(1);
    }

    @Test
    void liveAsAnythingButRoot_refuses_andChangesNothing(@TempDir Path dir) throws Exception {
        var h = fresh(dir);
        h.put("fake/uid", "1000\n");
        var before = h.snapshot();

        var out = h.script("v1-stop", "--live", TIP);

        assertThat(out.rc()).as(out.output()).isEqualTo(1);
        assertThat(out.output()).contains("REFUSE").contains("acts as root");
        assertThat(h.snapshot()).isEqualTo(before);
        assertThat(mutatingCalls(h)).isEmpty();
    }

    @Test
    void anUnreadableRecord_makesASecondV1StopRefuse_itIsNotNoRecord(@TempDir Path dir) throws Exception {
        var h = fresh(dir);
        assertThat(h.script("v1-stop", "--live", TIP).rc()).isZero();
        var record = h.root().resolve(RECORD);
        var body = Files.readString(record);
        Files.setPosixFilePermissions(record, java.util.Set.of());

        var out = h.script("v1-stop", "--live", TIP);

        Files.setPosixFilePermissions(record, PosixFilePermissions.fromString("rw-------"));
        assertThat(out.rc()).as("an unreadable record is not an absent one: " + out.output()).isEqualTo(1);
        assertThat(Files.readString(record)).as("the true prior state is not overwritten").isEqualTo(body);
    }

    /// The chain of a script and its lib is judged BEFORE the lib runs as root: a lib that others can write must not get to run at all.
    @Test
    void aLibOthersCanWrite_neverRuns(@TempDir Path dir) throws Exception {
        var marker = dir.resolve("lib-ran");
        var control = fresh(Files.createDirectories(dir.resolve("ok")));
        Files.writeString(control.cut().resolve("cutover-lib.sh"), Files.readString(control.cut().resolve("cutover-lib.sh")) + "\n: > \"" + marker + "\"\n");
        control.script("v1-stop");
        assertThat(marker).as("control: a trusted lib runs, so the marker proves what the test can see").exists();
        Files.delete(marker);

        var h = fresh(Files.createDirectories(dir.resolve("bad")));
        Files.writeString(h.cut().resolve("cutover-lib.sh"), Files.readString(h.cut().resolve("cutover-lib.sh")) + "\n: > \"" + marker + "\"\n");
        Files.setPosixFilePermissions(h.cut().resolve("cutover-lib.sh"), PosixFilePermissions.fromString("rwxrwxr-x"));

        var out = h.script("v1-stop", "--live", TIP);

        assertThat(out.rc()).as(out.output()).isEqualTo(1);
        assertThat(marker).as("the group-writable lib never ran").doesNotExist();
    }

    @Test
    void theShippedList_isExactlyTheRulingsEightEntries_withNoGlobAndNoUnverifiedLine() throws Exception {
        var entries = Files.readAllLines(CUT.resolve("v1-units")).stream().filter(l -> !l.isBlank() && !l.startsWith("#")).toList();

        assertThat(entries).containsExactlyInAnyOrderElementsOf(V1_LIST);
        assertThat(String.join("\n", Files.readAllLines(CUT.resolve("v1-units")).stream().filter(l -> !l.startsWith("#")).toList())).doesNotContain("unverified").doesNotContain("*");
    }

    @Test
    void rollbackWithoutARecord_refuses_andChangesNothing(@TempDir Path dir) throws Exception {
        var h = fresh(dir);
        var before = h.snapshot();

        var out = h.script("temper-rollback", "--live", TIP);

        assertThat(out.rc()).as(out.output()).isEqualTo(1);
        assertThat(h.snapshot()).isEqualTo(before);
        assertThat(mutatingCalls(h)).isEmpty();
    }

    /// A rollback that is told the state is wrong cannot report success: the record says a unit was enabled, the unit is gone from the host.
    @Test
    void rollback_isRed_whenAnActIsSkippedOrFails(@TempDir Path dir) throws Exception {
        var h = fresh(dir);
        assertThat(h.script("v1-stop", "--live", TIP).rc()).isZero();
        Files.delete(h.root().resolve("fake/units/system/bb-jdk-update.timer"));

        var back = h.script("temper-rollback", "--live", TIP);

        assertThat(back.rc()).as(back.output()).isEqualTo(2);
        assertThat(back.output()).contains("RED");
        assertThat(h.get(RECORD)).as("the record stays for another try").contains("unit ");
    }

    private static final Pattern TAG = Pattern.compile("# (act|guard):([a-z0-9-]+)\\s*$");

    /// Mutation probe: every line tagged `# act:<id>` (the acts) or `# guard:<id>` (the refusals) is deleted in a copy of the scripts, and its
    /// scenario must go red; each scenario is first required to be green on the original.
    @Test
    void everyActAndGuard_isLoadBearing(@TempDir Path dir) throws Exception {
        var counter = new Object() {
            int n = 0;
            Host fresh(List<String> list) throws Exception { return Host.create(Files.createDirectories(dir.resolve("m" + n++)), "$6$salt$hash", list); }
        };
        java.util.function.Function<String, List<String>> scenarios = id -> {
            try {
                if (id.equals("guard:unverified")) {
                    var h = counter.fresh(Stream.concat(V1_LIST.stream(), Stream.of("system x.service # unverified")).toList());
                    var out = h.script("v1-stop", "--live", TIP);
                    return out.rc() == 1 && !h.has("var/lib/temper-cutover") ? List.of() : List.of("unverified did not refuse: rc " + out.rc());
                }
                if (id.equals("guard:glob")) {
                    var list = new ArrayList<>(V1_LIST); list.add("system bb-*");
                    var h = counter.fresh(list);
                    var out = h.script("v1-stop", "--live", TIP);
                    return out.rc() == 1 && !h.has("var/lib/temper-cutover") ? List.of() : List.of("a glob in the list was accepted: rc " + out.rc());
                }
                if (id.equals("guard:record-exists")) {
                    var h = counter.fresh(V1_LIST);
                    h.script("v1-stop", "--live", TIP);
                    var first = h.get(RECORD);
                    var out = h.script("v1-stop", "--live", TIP);
                    return out.rc() == 1 && out.output().contains("record already exists") && h.get(RECORD).equals(first) ? List.of() : List.of("a second v1-stop was not refused for the record: rc " + out.rc());
                }
                if (id.equals("guard:no-record")) {
                    var h = counter.fresh(V1_LIST);
                    var out = h.script("temper-rollback", "--live", TIP);
                    return out.rc() == 1 && mutatingCalls(h).isEmpty() ? List.of() : List.of("rollback ran without a record: rc " + out.rc());
                }
                if (id.equals("act:a1b-stop-triggered")) {
                    var h = counter.fresh(V1_LIST);
                    h.put("fake/units/user/bb-co-gc.service", CutoverCensusIT.unit("static", "active", "aether", "/home/aether/bin/gc", "", ""));
                    var out = h.script("v1-stop", "--live", TIP);
                    return out.rc() == 0 && h.get("fake/units/user/bb-co-gc.service").contains("active=inactive") ? List.of() : List.of("a timer's service was left running: rc " + out.rc() + " " + out.output().lines().filter(l -> l.contains("triggered")).toList());
                }
                if (id.equals("act:a2b-disable-runtime")) {
                    var h = counter.fresh(V1_LIST);
                    h.put("fake/units/system/bb-jdk-update.timer", "enabled=enabled-runtime\nactive=active\nuser=root\nexec=/usr/bin/true\nwd=\ntriggers=bb-jdk-update.service\n");
                    var out = h.script("v1-stop", "--live", TIP);
                    return out.rc() == 0 ? List.of() : List.of("a /run link was left: rc " + out.rc() + " " + out.output().lines().filter(l -> l.startsWith("unit still on")).toList());
                }
                if (id.equals("act:r1b-stop-v2-container") || id.equals("act:r1-stop-v2") || id.equals("act:r2-disable-v2")) { return story(counter.fresh(V1_LIST)); }
                if (id.equals("act:r10b-repause-container")) {
                    var h = counter.fresh(V1_LIST);
                    h.put("fake/containers/kiln-pg", "status=paused\npolicy=always\nretries=0\n");
                    return story(h);
                }
                if (id.equals("act:r7-enable-runtime")) {
                    // step 2's plain `disable` cannot leave an enabled-runtime record on a green host, so the record is forged to say it and the rollback must put it back
                    var h = counter.fresh(V1_LIST);
                    var stop = h.script("v1-stop", "--live", TIP);
                    if (stop.rc() != 0) { return List.of("v1-stop rc " + stop.rc()); }
                    h.put(RECORD, h.get(RECORD).replace("unit system bb-jdk-update.timer enabled ", "unit system bb-jdk-update.timer enabled-runtime "));
                    var back = h.script("temper-rollback", "--live", TIP);
                    var unit = h.get("fake/units/system/bb-jdk-update.timer");
                    return back.rc() == 0 && unit.contains("enabled=enabled-runtime") ? List.of() : List.of("rollback rc " + back.rc() + ", unit: " + unit.replace('\n', ' '));
                }
                return story(counter.fresh(V1_LIST));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        };

        var tags = new ArrayList<String>();
        for (var script : List.of("v1-stop", "temper-rollback")) {
            for (var line : Files.readAllLines(CUT.resolve(script))) {
                var m = TAG.matcher(line);
                if (m.find()) { tags.add(script + "|" + m.group(1) + ":" + m.group(2)); }
            }
        }
        assertThat(tags).as("the tagged acts and guards").hasSizeGreaterThanOrEqualTo(15);

        for (var id : tags.stream().map(t -> t.substring(t.indexOf('|') + 1)).distinct().toList()) {
            assertThat(scenarios.apply(id)).as("original, scenario " + id).isEmpty();
        }
        var survivors = new ArrayList<String>();
        for (var tag : tags) {
            var script = tag.substring(0, tag.indexOf('|'));
            var id = tag.substring(tag.indexOf('|') + 1);
            var mutated = new ArrayList<String>();
            var changed = 0;
            for (var line : Files.readAllLines(CUT.resolve(script))) {
                var m = TAG.matcher(line);
                if (m.find() && (m.group(1) + ":" + m.group(2)).equals(id)) {
                    mutated.add(line.stripLeading().startsWith("if ") ? line.replaceFirst("^(\\s*)if .*?; then", "$1if false; then") : ": mutated");
                    changed++;
                } else {
                    mutated.add(line);
                }
            }
            assertThat(changed).as("mutation of " + tag).isGreaterThan(0);
            var violations = withMutant(script, mutated, () -> scenarios.apply(id));
            System.out.println("MUTANT " + tag + (violations.isEmpty() ? " SURVIVED" : " RED: " + violations.get(0)));
            if (violations.isEmpty()) { survivors.add(tag); }
        }
        assertThat(survivors).as("mutants no scenario caught").isEmpty();
    }

    /// Runs `body` while `script` of every Host created in it is the mutated copy.
    static List<String> withMutant(String script, List<String> mutated, java.util.concurrent.Callable<List<String>> body) throws Exception {
        MUTANT.set(new String[] {script, String.join("\n", mutated) + "\n"});
        try {
            return body.call();
        } finally {
            MUTANT.remove();
        }
    }

    static final ThreadLocal<String[]> MUTANT = new ThreadLocal<>();
}
