package org.pragmatica.temper.v2.ops.cutover;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.assertThat;

/// Fidelity of the fake host tools in `src/test/resources/cutover-fakes/fake-tool`. Every cutover test stands on these fakes, so each divergence from the
/// real tool that would hide a defect is pinned here: a check returns what the fake gets wrong (empty = faithful), and
/// [#everyFidelityCheckCanGoRed] rewrites one line of the fake per check and requires the check to turn red, so a check that cannot fail is found.
/// Honest limits, all [unverified: written from man pages, no real host]: the user manager is modelled by `--machine=aether@.host` and a down
/// flag; docker ps/inspect print the fields v1-stop reads only; systemctl show prints the properties asked for only.
class CutoverFakesIT {
    @FunctionalInterface
    interface Check { List<String> run(CutoverIT.Host h) throws Exception; }

    static CutoverIT.Outcome call(CutoverIT.Host h, String tool, String... args) throws Exception {
        var cmd = new ArrayList<String>(List.of("bash", h.dir().resolve("bin/" + tool).toString()));
        cmd.addAll(List.of(args));
        return h.run(cmd, Map.of());
    }

    static void expect(List<String> bad, boolean ok, String what) { if (!ok) { bad.add(what); } }

    static final String MACHINE = "--machine=aether@.host";
    static final String LINK = "home/aether/.config/systemd/user/timers.target.wants/bb-co-gc.timer";

    /// systemctl --user: only through --machine=aether@.host, a down manager answers nothing, `disable` removes the enable link under ~aether
    /// (timers in timers.target.wants), `enable` makes it, `show` prints ExecStart in the real `{ path=... }` form.
    static List<String> userManager(CutoverIT.Host h) throws Exception {
        var bad = new ArrayList<String>();
        expect(bad, call(h, "systemctl", "--user", "show", "-p", "UnitFileState", "bb-co-gc.timer").rc() != 0, "systemctl --user without --machine reached aether's manager");
        var shown = call(h, "systemctl", "--user", MACHINE, "show", "-p", "ExecStart", "kiln.service");
        expect(bad, shown.output().contains("ExecStart={ path=/home/aether/kiln/run ;"), "show ExecStart is not in the real { path=... } form: " + shown.output());
        call(h, "systemctl", "--user", MACHINE, "disable", "bb-co-gc.timer");
        expect(bad, !h.has(LINK), "disable left the enable link");
        expect(bad, call(h, "systemctl", "--user", MACHINE, "show", "-p", "UnitFileState", "bb-co-gc.timer").output().contains("UnitFileState=disabled"), "UnitFileState after disable");
        call(h, "systemctl", "--user", MACHINE, "enable", "bb-co-gc.timer");
        expect(bad, h.has(LINK), "enable did not make the link");
        h.put("fake/user-manager-down", "");
        expect(bad, call(h, "systemctl", "--user", MACHINE, "show", "kiln.service").rc() != 0, "a down manager answered");
        return bad;
    }

    /// docker: ps -a lists names, inspect fails on a missing container, update keeps the retry count, start of temper-pg fails while temper2-pg runs.
    static List<String> docker(CutoverIT.Host h) throws Exception {
        var bad = new ArrayList<String>();
        expect(bad, call(h, "docker", "ps", "-a", "--format", "{{.Names}}").output().lines().sorted().toList().equals(List.of("grafana", "kiln-pg", "temper-pg")), "docker ps -a does not list every container");
        expect(bad, call(h, "docker", "inspect", "--type", "container", "-f", "{{.State.Status}}", "ghost").rc() != 0, "inspect of a missing container succeeded");
        call(h, "docker", "update", "--restart=on-failure:5", "grafana");
        expect(bad, h.get("fake/containers/grafana").contains("policy=on-failure") && h.get("fake/containers/grafana").contains("retries=5"), "update lost the retry count");
        h.put("fake/containers/temper2-pg", "status=running\npolicy=always\nretries=0\n");
        call(h, "docker", "stop", "temper-pg");
        expect(bad, call(h, "docker", "start", "temper-pg").rc() != 0, "start of temper-pg worked while temper2-pg runs");
        return bad;
    }

    /// stop of a unit takes the process that runs its ExecStart with it, nothing else; ps lists the rest.
    static List<String> processes(CutoverIT.Host h) throws Exception {
        var bad = new ArrayList<String>();
        expect(bad, call(h, "ps", "-eww", "-o", "pid=,args=").output().contains("4001 /usr/bin/bash --login"), "ps does not list the owner's shell as pid + args");
        call(h, "systemctl", "--user", MACHINE, "stop", "kiln.service");
        var procs = h.get("fake/procs");
        expect(bad, !procs.contains("/home/aether/kiln/run"), "stop left the unit's process");
        expect(bad, procs.contains("4001 aether /usr/bin/bash --login") && procs.contains("/home/aether/kiln/controller"), "stop took another process");
        h.put("fake/no-stop", "temper-controller.service\n");
        call(h, "systemctl", "--user", MACHINE, "stop", "temper-controller.service");
        expect(bad, h.get("fake/units/user/temper-controller.service").contains("active=active"), "no-stop did not hold a unit up");
        return bad;
    }

    /// root-io runs a tool with a fixed environment: the fake finds its root and its log from where it lives.
    static List<String> location(CutoverIT.Host h) throws Exception {
        var bad = new ArrayList<String>();
        var cmd = new ArrayList<String>(List.of("env", "-i", "PATH=/usr/bin:/bin", h.dir().resolve("bin/getent").toString(), "passwd", "aether"));
        var out = h.run(cmd, Map.of());
        expect(bad, out.rc() == 0 && out.output().startsWith("aether:x:1001"), "getent passwd aether under a cleared environment: " + out.output());
        return bad;
    }

    static final Map<String, Check> CHECKS = new LinkedHashMap<>();
    static {
        CHECKS.put("userManager", CutoverFakesIT::userManager);
        CHECKS.put("docker", CutoverFakesIT::docker);
        CHECKS.put("processes", CutoverFakesIT::processes);
        CHECKS.put("location", CutoverFakesIT::location);
    }

    @Test
    void theFakesBehaveAsTheRealToolsDoWhereItMattered(@TempDir Path dir) throws Exception {
        var failures = new ArrayList<String>();
        var n = 0;
        for (var c : CHECKS.entrySet()) { CHECKS.get(c.getKey()).run(CutoverItemsIT.host(dir, "f" + n++)).forEach(v -> failures.add(c.getKey() + ": " + v)); }
        assertThat(failures).isEmpty();
    }

    /// One rewrite of the fake per check (a line replaced); the check must say so.
    static final Map<String, String[]> BREAKS = new LinkedHashMap<>();
    static {
        BREAKS.put("userManager", new String[] {"rm -f \"$(wants_dir \"$1\")/$1\"", ": no-remove"});
        BREAKS.put("docker", new String[] {"setv \"$c\" retries \"${pol#*:}\"", ":"});
        BREAKS.put("processes", new String[] {"kill_exec \"$(getv \"$u\" exec)\";", ":;"});
        BREAKS.put("location", new String[] {": \"${FAKE_ROOT:=$here/../root}\";", ": \"${FAKE_ROOT:=/nonexistent}\";"});
    }

    @Test
    void everyFidelityCheckCanGoRed(@TempDir Path dir) throws Exception {
        var survivors = new ArrayList<String>();
        var fake = Files.readString(CutoverIT.FAKES.resolve("fake-tool"));
        var n = 0;
        for (var b : BREAKS.entrySet()) {
            assertThat(fake).as("the line the break rewrites: " + b.getKey()).contains(b.getValue()[0]);
            var h = CutoverItemsIT.host(dir, "b" + n++);
            for (var t : List.of("systemctl", "docker", "ps", "getent")) { Files.writeString(h.dir().resolve("bin/" + t), fake.replace(b.getValue()[0], b.getValue()[1])); }
            if (CHECKS.get(b.getKey()).run(h).isEmpty()) { survivors.add(b.getKey()); }
        }
        assertThat(survivors).as("fidelity checks that cannot fail").isEmpty();
    }
}
