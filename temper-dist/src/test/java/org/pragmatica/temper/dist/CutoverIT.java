package org.pragmatica.temper.dist;

import org.pragmatica.temper.testsupport.HermeticProcess;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// `ops/v2/cutover/v1-stop` (bigbang-plan section 3 step 2) and `temper-rollback`, its inverse, over a fake root with fake
/// systemctl, loginctl, usermod, passwd, gpasswd, pkill, pgrep, crontab and docker first on PATH (`ops/v2/cutover/test`):
/// no real host is touched.
///
/// What the tests pin: (1) v1-stop then temper-rollback leaves every recorded file of the fake root byte-identical, for a
/// password account, an account with an empty password and an already-locked one; (2) a unit that names aether, is enabled
/// or active and is absent from `v1-units` makes v1-stop REFUSE with nothing stopped (the census); (3) a missing record,
/// an existing record and any `# unverified` line refuse; (4) every act of both scripts, tagged `# act:<id>` in the
/// source, is load-bearing: [#everyActAndGuard_isLoadBearing] deletes each tagged line in a copy and requires its scenario
/// to go red, and the scenario is first required to be green on the original.
class CutoverIT {
    static final Path CUT = Path.of("..", "ops", "v2", "cutover").toAbsolutePath().normalize();
    private static final List<String> TOOLS = List.of("id", "getent", "chage", "stat", "systemctl", "loginctl", "usermod", "passwd", "gpasswd", "pkill", "pgrep", "crontab", "at", "atq", "atrm",
                                                   "runuser", "su", "docker", "sshd", "ssh-decision");
    static final List<String> V1_LIST = List.of("system temper-controller.service", "system kiln.service", "system temper-alarm.timer",
                                                        "system temper-alarm.service", "system bb-co-gc*", "user bb-watch.service",
                                                        "container kiln-pg", "container temper-pg", "crontab aether");
    static final List<String> V2_UNITS = List.of("temperd.service", "temper-agent.service");

    record Outcome(int rc, String output) {}

    /// One fake bigboy: the root, the fake tools' bin, a copy of the scripts (mutable), and the call log.
    record Host(Path dir, String hash) {
        Path root() { return dir.resolve("root"); }
        Path cut() { return dir.resolve("cut"); }
        Path log() { return dir.resolve("calls.log"); }

        static Host create(Path dir, String hash, List<String> list) throws Exception {
            var host = new Host(dir, hash);
            var bin = Files.createDirectories(dir.resolve("bin"));
            for (var tool : TOOLS) { copyExec(CUT.resolve("test/fake-tool"), bin.resolve(tool)); }
            Files.createDirectories(host.cut());
            try (Stream<Path> files = Files.list(CUT)) {
                for (var f : (Iterable<Path>) files.filter(Files::isRegularFile)::iterator) { copyExec(f, host.cut().resolve(f.getFileName())); }
            }
            var mutant = MUTANT.get();
            if (mutant != null) { Files.writeString(host.cut().resolve(mutant[0]), mutant[1]); }
            Files.write(host.cut().resolve("v1-units"), list);
            Files.createFile(host.log());
            var made = host.run(List.of("bash", CUT.resolve("test/make-root").toString(), host.root().toString()), Map.of("HASH", hash));
            assertThat(made.rc()).as(made.output()).isZero();
            return host;
        }

        Outcome script(String name, String... args) throws Exception {
            var cmd = new ArrayList<String>(List.of("bash", cut().resolve(name).toString()));
            cmd.addAll(List.of(args));
            return run(cmd, Map.of());
        }

        Outcome run(List<String> cmd, Map<String, String> env) throws Exception {
            var builder = HermeticProcess.cleared(HermeticProcess.builder(cmd));
            var e = builder.environment();
            e.put("HOME", dir.toString());
            e.put("PATH", dir.resolve("bin") + ":/usr/bin:/bin");
            e.put("FAKE_ROOT", root().toString());
            e.put("CUTOVER_ROOT", root().toString());
            e.put("FAKE_LOG", log().toString());
            e.put("CUTOVER_WAIT", "0");
            e.put("CUTOVER_GRACE", "0");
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

        /// Every file and directory of the root as path -> content, except what a rollback cannot restore (killed processes), the
        /// record itself, and the v2 units (they are installed after step 2 and are asserted separately).
        Map<String, String> snapshot() throws IOException {
            var out = new TreeMap<String, String>();
            try (Stream<Path> walk = Files.walk(root())) {
                for (var p : (Iterable<Path>) walk::iterator) {
                    var rel = root().relativize(p).toString();
                    if (rel.isEmpty() || rel.startsWith("var/lib/temper-cutover") || rel.equals("fake/procs") || rel.equals("fake/um-pending")
                        || V2_UNITS.stream().anyMatch(u -> rel.equals("fake/units/system/" + u))) { continue; }
                    out.put(rel, Files.isDirectory(p) ? "<dir>" : rel.equals("etc/group") ? membersAsSets(Files.readString(p)) : Files.readString(p));
                }
            }
            return out;
        }

        List<String> calls() throws IOException { return Files.readAllLines(log()); }

        /// Field `n` (1-based) of aether's line in etc/shadow.
        String shadow(int n) throws IOException {
            return get("etc/shadow").lines().filter(l -> l.startsWith("aether:")).findFirst().orElseThrow().split(":", -1)[n - 1];
        }

        /// A fault for `tool`: it exits `rc` with `message` when its arguments contain every `&`-separated part of `pattern`.
        void fail(String tool, String pattern, String message) throws IOException {
            var f = root().resolve("fake/fail/" + tool);
            Files.createDirectories(f.getParent());
            Files.writeString(f, pattern + "|" + message + "|1\n", java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        }

        /// What `stat` reports for a path ending in `suffix` (default: root-owned, 755 for directories and executables, 644 otherwise).
        void statOverride(String suffix, int uid, String mode) throws IOException {
            Files.writeString(root().resolve("fake/stat-override"), suffix + " " + uid + " " + mode + "\n",
                              java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        }

        /// The ground truth of what aether can still do: "ssh-key-auth no" and so on (see fake-tool ssh-decision).
        Map<String, String> decision() throws Exception {
            var out = run(List.of("bash", dir.resolve("bin/ssh-decision").toString()), Map.of());
            var m = new TreeMap<String, String>();
            out.output().lines().forEach(l -> { var kv = l.split(" ", 2); if (kv.length == 2) { m.put(kv[0], kv[1]); } });
            return m;
        }

        /// What aether can still do, as violations: every capability the decision model says is open.
        List<String> reach() throws Exception {
            var bad = new ArrayList<String>();
            decision().forEach((k, v) -> { if (v.equals("yes")) { bad.add("aether can still: " + k); } });
            return bad;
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

    /// etc/group with each member list sorted: gpasswd -a appends, so the order of a list is not part of a membership (fixlist item 2).
    static String membersAsSets(String group) {
        return group.lines().map(l -> {
            var f = l.split(":", -1);
            if (f.length < 4) { return l; }
            f[3] = java.util.Arrays.stream(f[3].split(",")).filter(x -> !x.isEmpty()).sorted().collect(Collectors.joining(","));
            return String.join(":", f);
        }).collect(Collectors.joining("\n", "", "\n"));
    }

    static void copyExec(Path from, Path to) throws IOException {
        Files.copy(from, to);
        Files.setPosixFilePermissions(to, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    static final String TIP = "abc1234";
    /// bb-co-gc-run.service with only a /run link (UnitFileState enabled-runtime); the default fixture has it persistently enabled so a
    /// test that is not about the runtime link does not fail on it.
    static final String RUNTIME_UNIT = "enabled=enabled-runtime\nactive=active\nuser=aether\nexec=/home/aether/bin/gc-run\nwd=\ntriggers=\n";

    /// What a correct v1-stop leaves; every line is a violation naming what is still on.
    static List<String> stoppedViolations(Host h) throws IOException {
        var bad = new ArrayList<String>();
        for (var u : List.of("system/temper-controller.service", "system/kiln.service", "system/temper-alarm.timer", "system/bb-co-gc.timer",
                             "system/bb-co-gc-run.service")) {
            var s = h.get("fake/units/" + u);
            if (!s.contains("active=inactive")) { bad.add(u + " still active"); }
            if (!s.contains("enabled=disabled")) { bad.add(u + " still enabled"); }
        }
        // C-BB6-USERUNITS: aether's user unit is not acted on (no disable, nothing under ~aether): it stays enabled and is down because the manager is
        var user = h.get("fake/units/user/bb-watch.service");
        if (!user.contains("active=inactive")) { bad.add("user/bb-watch.service still active: the user manager is not down"); }
        if (!user.contains("enabled=enabled") || !h.has("home/aether/.config/systemd/user/default.target.wants/bb-watch.service")) { bad.add("user/bb-watch.service was touched"); }
        for (var c : List.of("kiln-pg", "temper-pg")) {
            if (!h.get("fake/containers/" + c).equals("status=exited\npolicy=no\nretries=0\n")) { bad.add("container " + c + ": " + h.get("fake/containers/" + c).replace('\n', ' ').trim()); }
        }
        if (h.has("var/spool/cron/crontabs/aether")) { bad.add("crontab still there"); }
        if (h.has("var/lib/systemd/linger/aether")) { bad.add("linger still on"); }
        if (!h.get("etc/passwd").contains("aether:x:1001:1001::/home/aether:/usr/sbin/nologin")) { bad.add("shell not nologin"); }
        if (!h.shadow(2).startsWith("!")) { bad.add("account not locked"); }
        if (h.get("etc/group").contains("aether") && Pattern.compile("^(docker|sudo):.*aether", Pattern.MULTILINE).matcher(h.get("etc/group")).find()) { bad.add("still in a group"); }
        if (h.has("fake/procs")) { bad.add("aether processes not killed"); }
        if (!h.get("fake/containers/grafana").equals("status=running\npolicy=always\nretries=0\n")) { bad.add("an unrelated container was touched"); }
        if (!h.get("fake/units/system/ssh.service").contains("active=active")) { bad.add("an unrelated unit was touched"); }
        return bad;
    }

    /// The whole story on one fake bigboy: v1-stop live, v2 installed and running, temper-rollback live. Violations are what a
    /// correct pair of scripts never produces.
    static List<String> story(Host h) throws Exception {
        var bad = new ArrayList<String>();
        var before = h.snapshot();
        var stop = h.script("v1-stop", "--live", TIP);
        if (stop.rc() != 0) { bad.add("v1-stop rc " + stop.rc() + ": " + stop.output().lines().filter(l -> l.startsWith("RED") || l.startsWith("REFUSE")).collect(Collectors.joining(" | "))); }
        bad.addAll(stoppedViolations(h));
        if (!h.calls().contains("pkill -U aether")) { bad.add("pkill -U aether was never run"); }
        if (!stop.output().contains("rollback: " + h.cut().resolve("temper-rollback") + " --live " + TIP)) { bad.add("the rollback line is not printed"); }
        for (var u : V2_UNITS) { h.put("fake/units/system/" + u, "enabled=enabled\nactive=active\nuser=temper\nexec=/opt/temper/bin\nwd=\n"); }
        var back = h.script("temper-rollback", "--live", TIP);
        if (back.rc() != 0) { bad.add("temper-rollback rc " + back.rc() + ": " + back.output().lines().filter(l -> l.startsWith("RED") || l.startsWith("REFUSE") || l.startsWith("<") || l.startsWith(">")).collect(Collectors.joining(" | "))); }
        var after = h.snapshot();
        if (!after.equals(before)) {
            var keys = new java.util.TreeSet<String>(before.keySet());
            keys.addAll(after.keySet());
            keys.stream().filter(k -> !java.util.Objects.equals(before.get(k), after.get(k))).forEach(k -> bad.add("differs after rollback: " + k));
        }
        for (var u : V2_UNITS) {
            var s = h.get("fake/units/system/" + u);
            if (!s.contains("active=inactive") || !s.contains("enabled=disabled")) { bad.add("v2 unit " + u + " still on"); }
        }
        if (!back.output().contains("export PATH=")) { bad.add("no Mac PATH line"); }
        return bad;
    }

    @Test
    void roundTrip_leavesTheRecordedStateByteIdentical_forEveryPasswordShape(@TempDir Path dir) throws Exception {
        for (var hash : List.of("$6$salt$hash", "", "!$6$salt$hash", "!")) {
            var h = Host.create(Files.createDirectories(dir.resolve("h" + Math.abs(hash.hashCode()))), hash, V1_LIST);

            var bad = story(h);

            assertThat(bad).as("hash '" + hash + "'").isEmpty();
        }
    }

    @Test
    void v1Stop_writesARootOnlyRecord_andPrintsTheRollbackLine(@TempDir Path dir) throws Exception {
        var h = Host.create(dir, "$6$salt$hash", V1_LIST);

        var stop = h.script("v1-stop", "--live", TIP);

        assertThat(stop.rc()).as(stop.output()).isZero();
        var record = h.root().resolve("var/lib/temper-cutover/v1-record");
        assertThat(Files.getPosixFilePermissions(record)).isEqualTo(PosixFilePermissions.fromString("rw-------"));
        assertThat(Files.getPosixFilePermissions(record.getParent())).isEqualTo(PosixFilePermissions.fromString("rwx------"));
        var text = Files.readString(record);
        assertThat(text).contains("# tip " + TIP, "unit system temper-controller.service enabled active", "unit user bb-watch.service enabled active",
                                  "unit system bb-co-gc-run.service enabled active", "container kiln-pg running always", "container temper-pg running unless-stopped",
                                  "shell /bin/bash", "lock P", "expire never", "linger yes", "group docker alice,aether", "group sudo aether,bob", "cron */5 * * * * /home/aether/bin/bb-sockwatch");
        assertThat(text).doesNotContain("grafana", "ssh.service");
    }

    @Test
    void dryRun_isTheDefault_changesNothing_andNamesEveryAct(@TempDir Path dir) throws Exception {
        var h = Host.create(dir, "$6$salt$hash", V1_LIST);
        var before = h.snapshot();

        var dry = h.script("v1-stop");

        assertThat(dry.rc()).as(dry.output()).isZero();
        assertThat(h.snapshot()).isEqualTo(before);
        assertThat(h.has("var/lib/temper-cutover")).isFalse();
        assertThat(h.calls()).noneMatch(c -> c.startsWith("usermod") || c.startsWith("gpasswd") || c.startsWith("pkill")
                                           || c.startsWith("loginctl") || c.contains(" stop ") || c.contains(" disable "));
        for (var id : List.of("a1-stop-unit", "a2-disable-unit", "a3-stop-container", "a4-no-restart", "a5-remove-crontab", "a6-disable-linger",
                              "a7-nologin-shell", "a8-lock", "a8b-expire", "a9-drop-group", "a10-pkill")) {
            assertThat(dry.output()).contains("DRY " + id + ":");
        }
        assertThat(h.script("v1-stop", "--live", TIP).rc()).isZero();
        var before2 = h.snapshot();
        var rb = h.script("temper-rollback");
        assertThat(rb.rc()).as(rb.output()).isZero();
        assertThat(h.snapshot()).isEqualTo(before2);
        assertThat(rb.output()).contains("DRY r3-restore-shell:", "DRY r5-restore-group: gpasswd -a aether docker");
    }

    /// The census enforcer. Failure input: a unit that runs as aether, enabled or active, but absent from v1-units -> REFUSE before any
    /// act. (Text that merely names aether, in ExecStart or WorkingDirectory of a unit that runs as someone else, is not v1: S2, CutoverCensusIT.)
    @Test
    void aUnitNamingAetherThatTheListMisses_refusesBeforeAnythingIsStopped(@TempDir Path dir) throws Exception {
        var cases = Map.of("enabled system unit", "system/extra.service|enabled=enabled\nactive=inactive\nuser=aether\nexec=/x\nwd=\n",
                           "active-only unit", "system/extra.service|enabled=static\nactive=active\nuser=aether\nexec=/x\nwd=\n",
                           "enabled user unit", "user/extra.service|enabled=enabled\nactive=inactive\nuser=\nexec=/home/aether/x\nwd=\n");
        for (var c : cases.entrySet()) {
            var h = Host.create(Files.createDirectories(dir.resolve("h" + Math.abs(c.getKey().hashCode()))), "$6$salt$hash", V1_LIST);
            var parts = c.getValue().split("\\|", 2);
            h.put("fake/units/" + parts[0], parts[1]);
            var before = h.snapshot();

            var stop = h.script("v1-stop", "--live", TIP);

            assertThat(stop.rc()).as(c.getKey() + ": " + stop.output()).isEqualTo(1);
            assertThat(stop.output()).contains("REFUSE", "extra.service");
            assertThat(h.snapshot()).as(c.getKey()).isEqualTo(before);
            assertThat(h.has("var/lib/temper-cutover")).as(c.getKey()).isFalse();
            assertThat(h.calls()).as(c.getKey()).noneMatch(l -> l.startsWith("usermod") || l.startsWith("pkill") || l.contains(" stop ") || l.contains(" disable "));
        }
    }

    @Test
    void anUnlistedCrontabOrCronFile_refuses(@TempDir Path dir) throws Exception {
        var noCron = V1_LIST.stream().filter(l -> !l.startsWith("crontab")).toList();
        var h = Host.create(dir.resolve("a"), "$6$salt$hash", noCron);
        assertThat(h.script("v1-stop", "--live", TIP).rc()).isEqualTo(1);

        var g = Host.create(dir.resolve("b"), "$6$salt$hash", V1_LIST);
        g.put("etc/cron.d/bb", "* * * * * aether /home/aether/bin/x\n");
        var out = g.script("v1-stop", "--live", TIP);
        assertThat(out.rc()).isEqualTo(1);
        assertThat(out.output()).contains("/etc/cron.d/bb");
    }

    @Test
    void anUnreachableUserManagerWithEnabledUserUnits_refuses(@TempDir Path dir) throws Exception {
        var h = Host.create(dir, "$6$salt$hash", V1_LIST);
        h.put("fake/user-manager-down", "");
        h.put("home/aether/.config/systemd/user/default.target.wants/bb-watch.service", "");

        var stop = h.script("v1-stop", "--live", TIP);

        assertThat(stop.rc()).as(stop.output()).isEqualTo(1);
        assertThat(stop.output()).contains("user manager is unreachable", "bb-watch.service");
        assertThat(h.calls()).noneMatch(l -> l.startsWith("usermod") || l.startsWith("pkill"));
    }

    @Test
    void anUnverifiedLine_refuses_andTheShippedListHoldsOnlyUnverifiedNames(@TempDir Path dir) throws Exception {
        var h = Host.create(dir, "$6$salt$hash", V1_LIST);
        Files.write(h.cut().resolve("v1-units"), Stream.concat(V1_LIST.stream(), Stream.of("system extra.service   # unverified: a guess")).toList());
        var before = h.snapshot();

        var stop = h.script("v1-stop", "--live", TIP);

        assertThat(stop.rc()).as(stop.output()).isEqualTo(1);
        assertThat(stop.output()).contains("REFUSE", "unverified");
        assertThat(h.snapshot()).isEqualTo(before);

        var shipped = Files.readAllLines(CUT.resolve("v1-units")).stream().filter(l -> !l.isBlank() && !l.stripLeading().startsWith("#")).toList();
        assertThat(shipped).isNotEmpty().allMatch(l -> l.contains("# unverified"));
        Files.copy(CUT.resolve("v1-units"), h.cut().resolve("v1-units"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        assertThat(h.script("v1-stop", "--live", TIP).rc()).isEqualTo(1);
        assertThat(h.script("v1-stop").rc()).as("DRY refuses too").isEqualTo(1);
    }

    @Test
    void census_printsWhatNamesAether_andChangesNothing(@TempDir Path dir) throws Exception {
        var h = Host.create(dir, "$6$salt$hash", List.of("# nothing listed yet"));
        h.put("fake/units/system/bb-co-gc-run.service", RUNTIME_UNIT);
        var before = h.snapshot();

        var census = h.script("v1-stop", "--census");

        assertThat(census.rc()).as(census.output()).isZero();
        assertThat(census.output()).contains("system temper-controller.service  # enabled=enabled active=active", "system kiln.service", "system bb-co-gc.timer",
                                             "system bb-co-gc-run.service  # enabled=enabled-runtime", "user bb-watch.service");
        assertThat(census.output()).doesNotContain("ssh.service", "cron.service");
        assertThat(h.snapshot()).isEqualTo(before);
    }

    @Test
    void aSecondV1Stop_refuses_becauseItWouldOverwriteTheTruePriorState(@TempDir Path dir) throws Exception {
        var h = Host.create(dir, "$6$salt$hash", V1_LIST);
        assertThat(h.script("v1-stop", "--live", TIP).rc()).isZero();
        var record = Files.readString(h.root().resolve("var/lib/temper-cutover/v1-record"));

        var again = h.script("v1-stop", "--live", TIP);

        assertThat(again.rc()).as(again.output()).isEqualTo(1);
        assertThat(again.output()).contains("record already exists");
        assertThat(Files.readString(h.root().resolve("var/lib/temper-cutover/v1-record"))).isEqualTo(record);
    }

    @Test
    void rollbackWithoutARecord_refuses_andChangesNothing(@TempDir Path dir) throws Exception {
        var h = Host.create(dir, "$6$salt$hash", V1_LIST);
        var before = h.snapshot();

        var back = h.script("temper-rollback", "--live", TIP);

        assertThat(back.rc()).as(back.output()).isEqualTo(1);
        assertThat(back.output()).contains("no record");
        assertThat(h.snapshot()).isEqualTo(before);
        assertThat(h.calls()).noneMatch(l -> l.startsWith("usermod") || l.startsWith("gpasswd") || l.contains(" start ") || l.contains(" enable "));
    }

    @Test
    void v1Stop_refusesABadTipAMissingTipAndAnUnknownFlag(@TempDir Path dir) throws Exception {
        var h = Host.create(dir, "$6$salt$hash", V1_LIST);
        assertThat(h.script("v1-stop", "--live", "not-a-sha").rc()).isEqualTo(1);
        assertThat(h.script("v1-stop", "--live").rc()).isEqualTo(1);
        assertThat(h.script("v1-stop", "--now").rc()).isEqualTo(1);
    }

    /// A rollback that is told the state is wrong cannot report success: the record says a unit was enabled, the unit is
    /// gone from the host.
    @Test
    void rollback_isRed_whenAnActIsSkippedOrFails(@TempDir Path dir) throws Exception {
        var h = Host.create(dir, "$6$salt$hash", V1_LIST);
        assertThat(h.script("v1-stop", "--live", TIP).rc()).isZero();
        Files.delete(h.root().resolve("fake/units/system/kiln.service"));

        var back = h.script("temper-rollback", "--live", TIP);

        assertThat(back.rc()).as(back.output()).isEqualTo(2);
        assertThat(back.output()).contains("RED");
        assertThat(h.has("var/lib/temper-cutover/v1-record")).as("the record stays for another try").isTrue();
    }

    private static final Pattern TAG = Pattern.compile("# (act|guard):([a-z0-9-]+)\\s*$");

    /// Mutation probe: every line tagged `# act:<id>` (the acts) or `# guard:<id>` (the refusals) is deleted in a copy of the
    /// scripts, and its scenario must go red; each scenario is first required to be green on the original.
    @Test
    void everyActAndGuard_isLoadBearing(@TempDir Path dir) throws Exception {
        var original = new Object() {
            int n = 0;
            Host fresh(String hash, List<String> list) throws Exception { return Host.create(Files.createDirectories(dir.resolve("m" + n++)), hash, list); }
        };
        var extraUnit = "enabled=enabled\nactive=active\nuser=aether\nexec=/x\nwd=\n";
        // scenario name -> violations
        java.util.function.Function<String, List<String>> scenarios = id -> {
            try {
                if (id.equals("guard:census")) {
                    var h = original.fresh("$6$salt$hash", V1_LIST);
                    h.put("fake/units/system/extra.service", extraUnit);
                    var out = h.script("v1-stop", "--live", TIP);
                    return out.rc() == 1 && !h.has("var/lib/temper-cutover") ? List.of() : List.of("census did not refuse: rc " + out.rc());
                }
                if (id.equals("guard:unverified")) {
                    var h = original.fresh("$6$salt$hash", Stream.concat(V1_LIST.stream(), Stream.of("system x.service # unverified")).toList());
                    var out = h.script("v1-stop", "--live", TIP);
                    return out.rc() == 1 && !h.has("var/lib/temper-cutover") ? List.of() : List.of("unverified did not refuse: rc " + out.rc());
                }
                if (id.equals("guard:record-exists")) {
                    var h = original.fresh("$6$salt$hash", V1_LIST);
                    h.script("v1-stop", "--live", TIP);
                    var first = h.get("var/lib/temper-cutover/v1-record");
                    var out = h.script("v1-stop", "--live", TIP);
                    return out.rc() == 1 && out.output().contains("record already exists") && h.get("var/lib/temper-cutover/v1-record").equals(first) ? List.of() : List.of("a second v1-stop was not refused for the record: rc " + out.rc() + " " + out.output().lines().filter(l -> l.startsWith("REFUSE")).toList());
                }
                if (id.equals("guard:no-record")) {
                    var h = original.fresh("$6$salt$hash", V1_LIST);
                    var out = h.script("temper-rollback", "--live", TIP);
                    return out.rc() == 1 && h.calls().stream().noneMatch(l -> l.startsWith("usermod")) ? List.of() : List.of("rollback ran without a record: rc " + out.rc());
                }
                if (id.equals("guard:list-match")) {
                    var list = new ArrayList<>(V1_LIST); list.add("system bb-*");
                    var h = original.fresh("$6$salt$hash", list);
                    h.put("fake/units/system/bb-agent.service", "enabled=enabled\nactive=active\nuser=root\nexec=/usr/local/bin/bb-agent\nwd=\ntriggers=\n");
                    var out = h.script("v1-stop", "--live", TIP);
                    return out.rc() == 1 && !h.has("var/lib/temper-cutover") ? List.of() : List.of("a list entry matching a root unit was accepted: rc " + out.rc());
                }
                if (id.equals("guard:at-job")) {
                    var h = original.fresh("$6$salt$hash", V1_LIST);
                    CutoverReachIT.queueAtJob(h, "aether");
                    var out = h.script("v1-stop", "--live", TIP);
                    return out.rc() == 1 && !h.has("var/lib/temper-cutover") ? List.of() : List.of("an at job of aether was accepted: rc " + out.rc());
                }
                if (id.equals("guard:record-trust")) {
                    var h = original.fresh("$6$salt$hash", V1_LIST);
                    if (h.script("v1-stop", "--live", TIP).rc() != 0) { return List.of("v1-stop did not run"); }
                    Files.setPosixFilePermissions(h.root().resolve("var/lib/temper-cutover"), PosixFilePermissions.fromString("rwxrwx---"));
                    var out = h.script("temper-rollback", "--live", TIP);
                    return out.rc() == 1 && h.has("var/lib/temper-cutover/v1-record") ? List.of() : List.of("a group-writable record directory was trusted: rc " + out.rc());
                }
                if (id.equals("act:a2b-disable-runtime")) {
                    var h = original.fresh("$6$salt$hash", V1_LIST);
                    h.put("fake/units/system/bb-co-gc-run.service", RUNTIME_UNIT);
                    var out = h.script("v1-stop", "--live", TIP);
                    return out.rc() == 0 ? List.of() : List.of("a /run link was left: rc " + out.rc() + " " + out.output().lines().filter(l -> l.startsWith("unit still on")).toList());
                }
                if (id.equals("act:r1b-stop-v2-container")) {
                    var h = original.fresh("$6$salt$hash", V1_LIST);
                    h.put("fake/containers/temper2-pg", "status=running\npolicy=always\nretries=0\n");
                    var bad = new ArrayList<>(story(h));
                    bad.removeIf(v -> v.contains("temper2-pg")); // the rollback is meant to change it
                    return h.get("fake/containers/temper2-pg").contains("status=exited") ? bad : List.of("temper2-pg still running after the rollback");
                }
                if (id.equals("act:r10b-repause-container")) {
                    var h = original.fresh("$6$salt$hash", V1_LIST);
                    h.put("fake/containers/kiln-pg", "status=paused\npolicy=always\nretries=0\n");
                    return story(h);
                }
                if (id.equals("act:r7-enable-runtime")) {
                    // a unit whose /run link only is enabled: step 2's plain `disable` cannot be what the record holds on a green host (item 4), so the
                    // record is forged to say enabled-runtime and the rollback must put exactly that back
                    var h = original.fresh("$6$salt$hash", V1_LIST);
                    var stop = h.script("v1-stop", "--live", TIP);
                    if (stop.rc() != 0) { return List.of("v1-stop rc " + stop.rc()); }
                    var rec = "var/lib/temper-cutover/v1-record";
                    h.put(rec, h.get(rec).replace("unit system bb-co-gc-run.service enabled ", "unit system bb-co-gc-run.service enabled-runtime "));
                    var back = h.script("temper-rollback", "--live", TIP);
                    var unit = h.get("fake/units/system/bb-co-gc-run.service");
                    return back.rc() == 0 && unit.contains("enabled=enabled-runtime") ? List.of() : List.of("rollback rc " + back.rc() + ", unit: " + unit.replace('\n', ' '));
                }
                return story(original.fresh(id.equals("act:r4b-unlock-empty") ? "" : "$6$salt$hash", V1_LIST));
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
        assertThat(tags).as("the tagged acts and guards").hasSizeGreaterThanOrEqualTo(27);

        // the instrument first: every scenario is green on the original scripts
        for (var id : tags.stream().map(t -> t.substring(t.indexOf('|') + 1)).distinct().toList()) {
            assertThat(scenarios.apply(id)).as("original, scenario " + id).isEmpty();
        }
        var survivors = new ArrayList<String>();
        for (var tag : tags) {
            var script = tag.substring(0, tag.indexOf('|'));
            var id = tag.substring(tag.indexOf('|') + 1);
            var lines = Files.readAllLines(CUT.resolve(script));
            var mutated = new ArrayList<String>();
            var changed = 0;
            for (var line : lines) {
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
