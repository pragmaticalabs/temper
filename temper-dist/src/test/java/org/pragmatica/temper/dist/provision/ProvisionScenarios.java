package org.pragmatica.temper.dist.provision;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;


/// The provisioner's claims, each one a method over a script path, so the same assertion runs against the real script (must pass)
/// and against a mutant of it (must throw: `ProvisionMutantTest`). A scenario that no mutant can turn red proves nothing.
final class ProvisionScenarios {
    /// The steps in the order the script runs them.
    static final List<String> STEPS = List.of("packages", "allow-lists", "user-temper", "linger", "user-tpc", "login-key", "gate-files",
                                              "sudoers", "etc-temper", "ledger", "slices", "seed-host");
    /// `a` must run before `b`, with the reason. Every step is named in at least one pair, so moving any step past its partner is a violation.
    static final List<String[]> BEFORE = List.of(
            new String[] {"packages", "user-temper", "newuidmap and newgidmap exist before the first subuid user"},
            new String[] {"allow-lists", "user-temper", "temper never has a window in which it may schedule"},
            new String[] {"user-temper", "linger", "linger names a user that exists"},
            new String[] {"user-temper", "user-tpc", "temper's uid is allocated first, so <T> is the same on every rebuilt host"},
            new String[] {"user-temper", "login-key", "the key lands in a home that belongs to temper"},
            new String[] {"user-temper", "etc-temper", "<T> is read from the passwd line"},
            new String[] {"user-temper", "sudoers", "the line names a user that exists"},
            new String[] {"gate-files", "sudoers", "the line never points at an absent broker"},
            new String[] {"gate-files", "ledger", "the ledger pins installed bytes, the gate's among them"},
            new String[] {"etc-temper", "ledger", "the ledger pins the installed inputs"},
            new String[] {"user-temper", "slices", "user-<T>.slice names the uid"},
            new String[] {"ledger", "seed-host", "line 1 is the host's first act, before seed-host appends"},
            new String[] {"slices", "seed-host", "seed-host's t_L lands on top of the infinity drop-in"},
            new String[] {"sudoers", "seed-host", "the gate is usable before seed-host acts"},
            new String[] {"login-key", "seed-host", "the host is reachable as temper before seed-host acts"});
    static final Pattern ACT = Pattern.compile("^act  (\\S+) done$", Pattern.MULTILINE);
    static final String V1 = "aether";

    private ProvisionScenarios() {}

    static ProvisionFixture fresh(Path work) throws IOException, InterruptedException {
        var f = new ProvisionFixture(work);

        f.writeTools();

        return f;
    }

    static List<String> actOrder(String out) {
        var found = new ArrayList<String>();
        var m = ACT.matcher(out);

        while (m.find()) {
            found.add(m.group(1));
        }

        return found;
    }

    /// Live on a fresh root: exit 0, every step done, the declared order, the steps' results.
    static void freshLive(Path script, Path work) throws Exception {
        var f = fresh(work);
        var r = f.live(script);

        assertThat(r.rc()).as(r.out()).isZero();

        var order = actOrder(r.out());

        assertThat(order).as("steps acted").containsExactlyInAnyOrderElementsOf(STEPS);

        for (var pair : BEFORE) {
            assertThat(order.indexOf(pair[0])).as("%s before %s: %s%n%s", pair[0], pair[1], pair[2], r.out()).isLessThan(order.indexOf(pair[1]));
        }

        assertThat(f.traceText().strip().lines().reduce((a, b) -> b)).as("seed-host is the last act").contains("seed-host apply");
    }

    /// The result of a fresh live run: no v1 identity in anything the provisioner wrote, the substitutions and the ledger exact.
    static void result(Path script, Path work) throws Exception {
        var f = fresh(work);

        for (var owner : List.of("backup", "temper", V1)) {
            f.plant("var/spool/cron/crontabs/" + owner, "# crontab of " + owner + "\n");
        }

        var r = f.live(script);

        assertThat(r.rc()).as(r.out()).isZero();

        var root = f.root;
        var cron = Files.readString(root.resolve("etc/cron.allow"));
        var at = Files.readString(root.resolve("etc/at.allow"));
        var rows = Files.readString(root.resolve("etc/temper/host-gates.rows"));
        var passwd = Files.readString(root.resolve("etc/passwd"));
        var temperUid = passwd.lines().filter(l -> l.startsWith("temper:")).findFirst().orElseThrow().split(":")[2];

        assertThat(cron).isEqualTo("backup\nroot\n");
        assertThat(at).isEqualTo("backup\nroot\n");
        assertThat(rows).contains("uid " + temperUid).contains("sha256:" + ProvisionFixture.DIGEST).doesNotContain("<T>").doesNotContain("<D>");
        assertThat(Files.readString(root.resolve("etc/temper/standing"))).isEmpty();
        assertThat(Files.readString(root.resolve("etc/sudoers.d/temper-gate"))).isEqualTo("temper ALL=(root) NOPASSWD: /usr/local/sbin/temper-gate\n");
        assertThat(Files.readString(root.resolve("etc/systemd/system/temper.slice"))).contains("MemoryMax=" + ProvisionFixture.Q0);
        assertThat(Files.readString(root.resolve("etc/systemd/system/user-" + temperUid + ".slice.d/90-temper.conf"))).contains("MemoryMax=infinity");
        assertThat(Files.readString(root.resolve("home/temper/.ssh/authorized_keys"))).isEqualTo(ProvisionFixture.KEY + "\n");
        assertThat(Files.readString(root.resolve("etc/subuid"))).startsWith("temper:");

        var ledger = Files.readString(root.resolve("etc/temper/ledger")).lines().toList();

        assertThat(ledger).hasSize(2);

        var fields = ledger.get(0).split(" ");

        assertThat(fields).hasSize(7);
        assertThat(fields[1]).isEqualTo("provision");
        assertThat(fields[2]).isEqualTo(md5(rows));
        assertThat(fields[3]).isEqualTo(md5(""));
        assertThat(fields[4]).isEqualTo(md5(Files.readString(root.resolve("etc/temper/hosts.map"))));
        assertThat(fields[5]).isEqualTo(md5(Files.readString(f.src.resolve("ops/v2/gate/rows/host-gates.rows"))));
        assertThat(fields[6]).isEqualTo(f.tip());

        for (var rel : List.of("etc/cron.allow", "etc/at.allow", "etc/sudoers.d/temper-gate", "etc/subuid", "etc/subgid", "home/temper/.ssh/authorized_keys",
                               "etc/systemd/system/temper.slice", "etc/temper/ledger")) {
            assertThat(Files.readString(root.resolve(rel)).toLowerCase()).as(rel).doesNotContain(V1);
        }

        assertThat(passwd.toLowerCase()).doesNotContain(V1);
    }

    /// A second live run: every step SKIP, no act, the root unchanged, no mutating tool call.
    static void secondRunSkips(Path script, Path work) throws Exception {
        var f = fresh(work);

        assertThat(f.live(script).rc()).isZero();

        var before = f.snapshot();
        var traceBefore = f.traceText();
        var r = f.live(script);

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(actOrder(r.out())).as(r.out()).isEmpty();

        for (var step : STEPS) {
            assertThat(r.out()).as(step).containsPattern("plan " + step + "\\s+SKIP");
        }

        assertThat(f.snapshot()).isEqualTo(before);
        assertThat(f.traceText()).isEqualTo(traceBefore);
    }

    /// Dry (no --live): the plan is printed, nothing is written, no mutating tool is called.
    static void dryWritesNothing(Path script, Path work) throws Exception {
        var f = fresh(work);
        var before = f.snapshot();
        var r = f.dry(script);

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(r.out()).contains("DRY: nothing written");

        for (var step : STEPS) {
            assertThat(r.out()).containsPattern("plan " + step + "\\s+DO");
        }

        assertThat(f.snapshot()).isEqualTo(before);
        assertThat(f.traceText()).isEmpty();
    }

    /// A host with `getent passwd aether` succeeding: refused before any write.
    static void aetherRefused(Path script, Path work) throws Exception {
        var f = fresh(work);

        f.appendPasswd("aether:x:1001:1001:v1:/home/aether:/bin/bash");

        var before = f.snapshot();
        var r = f.live(script);

        assertThat(r.rc()).as(r.out()).isEqualTo(3);
        assertThat(r.out()).contains("REFUSED").contains("v1 identity");
        assertThat(f.snapshot()).isEqualTo(before);
        assertThat(f.traceText()).isEmpty();
    }

    /// A uid temper this provisioner did not make: refused, the root untouched.
    static void foreignTemperRefused(Path script, Path work) throws Exception {
        var f = fresh(work);

        f.appendPasswd("temper:x:1005:1005:somebody else:/home/temper:/bin/bash");

        var before = f.snapshot();
        var r = f.live(script);

        assertThat(r.rc()).as(r.out()).isEqualTo(3);
        assertThat(r.out()).contains("uid temper exists");
        assertThat(f.snapshot()).isEqualTo(before);
        assertThat(f.traceText()).isEmpty();
    }

    /// A foreign state met by a LATER step (a sudoers file that is not ours) is found in the plan pass: nothing was written by the earlier steps.
    static void foreignFileRefusedBeforeAnyWrite(Path script, Path work) throws Exception {
        var f = fresh(work);

        f.plant("etc/sudoers.d/temper-gate", "temper ALL=(ALL) NOPASSWD: ALL\n");

        var before = f.snapshot();
        var r = f.live(script);

        assertThat(r.rc()).as(r.out()).isEqualTo(3);
        assertThat(r.out()).containsPattern("plan sudoers\\s+REFUSE");
        assertThat(f.snapshot()).isEqualTo(before);
        assertThat(f.traceText()).isEmpty();
    }

    /// seed-host absent: refused before any write, and no stub appears.
    static void seedHostAbsentRefused(Path script, Path work) throws Exception {
        var f = fresh(work);

        f.removeSeedHost();

        var before = f.snapshot();
        var r = f.live(script);

        assertThat(r.rc()).as(r.out()).isEqualTo(3);
        assertThat(r.out()).contains("seed-host");
        assertThat(f.snapshot()).isEqualTo(before);
        assertThat(Files.exists(f.root.resolve("usr/local/sbin/seed-host"))).isFalse();
        assertThat(f.traceText()).isEmpty();
    }

    /// A tool whose `--help` lacks a flag the provisioner uses: refused in the preflight.
    static void flagAbsentRefused(Path script, Path work) throws Exception {
        var f = new ProvisionFixture(work).without("useradd", "--create-home");

        f.writeTools();

        var before = f.snapshot();
        var r = f.live(script);

        assertThat(r.rc()).as(r.out()).isEqualTo(3);
        assertThat(r.out()).contains("--create-home");
        assertThat(f.snapshot()).isEqualTo(before);
    }

    /// `visudo -cf` runs on the aside file, before the sudoers file exists; a rejection leaves no sudoers file and no aside.
    static void visudoGuardsTheLine(Path script, Path work) throws Exception {
        var f = fresh(work);

        f.flag("visudo.reject");

        var r = f.live(script);

        assertThat(r.rc()).as(r.out()).isEqualTo(4);
        assertThat(Files.exists(f.root.resolve("etc/sudoers.d/temper-gate"))).isFalse();
        assertThat(Files.exists(f.root.resolve("etc/sudoers.d/.temper-gate.new"))).isFalse();
        assertThat(f.traceText()).contains("visudo final-absent").doesNotContain("final-present");
    }

    /// A step that fails (chown) ends the run with exit 4; after the cause is gone the next run SKIPs what was done and finishes the rest.
    static void resumes(Path script, Path work) throws Exception {
        var f = fresh(work);

        f.flag("chown.reject");

        var first = f.live(script);

        assertThat(first.rc()).as(first.out()).isEqualTo(4);
        assertThat(actOrder(first.out())).contains("user-temper").doesNotContain("login-key", "seed-host");

        f.unflag("chown.reject");

        var second = f.live(script);

        assertThat(second.rc()).as(second.out()).isZero();
        assertThat(second.out()).containsPattern("plan user-temper\\s+SKIP").containsPattern("plan login-key\\s+DO");
        assertThat(actOrder(second.out())).doesNotContain("user-temper", "packages");
        assertThat(actOrder(second.out())).contains("login-key", "seed-host");
    }

    /// `--live` with a tip that is not the source's HEAD: refused, nothing written.
    static void wrongTipRefused(Path script, Path work) throws Exception {
        var f = fresh(work);
        var before = f.snapshot();
        var r = f.provision(script, "--live", "0".repeat(40));

        assertThat(r.rc()).as(r.out()).isEqualTo(3);
        assertThat(f.snapshot()).isEqualTo(before);
    }

    static String md5(String s) {
        try {
            var d = java.security.MessageDigest.getInstance("MD5").digest(s.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            var sb = new StringBuilder();

            for (var b : d) {
                sb.append(String.format("%02x", b));
            }

            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
