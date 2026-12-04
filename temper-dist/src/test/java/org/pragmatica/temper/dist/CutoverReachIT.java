package org.pragmatica.temper.dist;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.assertThat;

/// S1 of fixlist B6 round 1 (the lock). Invariant: after step 2 aether can neither authenticate (password, key, any PAM path), nor open a
/// session or forward a port, nor have anything run as it (cron, at, systemd user manager). The ground truth is `ssh-decision`, the fake's
/// model of what sshd, PAM, cron, atd and systemd would let aether do ([CutoverFakesIT] pins it against the real tools' rules). A v1-stop that
/// exits 0 while that model says "yes" is the failure; REFUSE (exit 1, nothing changed) and RED (exit 2) are both honest answers, a
/// blanket answer is not: the control scenarios, where the lock does close every door, must stay green.
class CutoverReachIT {
    /// What one scenario does to the default fixture (a v1 aether with a key in ~aether/.ssh, UsePAM yes, nothing queued).
    interface Setup { void apply(CutoverIT.Host h) throws Exception; }

    static final Map<String, Setup> OPEN_DOORS = new TreeMap<>(Map.<String, Setup>of(
        "key in authorized_keys, UsePAM yes (the lock does not reach pam_unix account)", h -> {},
        "key from AuthorizedKeysCommand only, no file", h -> {
            Files.delete(h.root().resolve("home/aether/.ssh/authorized_keys"));
            h.put("etc/ssh/sshd_config", "UsePAM yes\nPasswordAuthentication no\nAuthorizedKeysCommand /usr/local/bin/keys\n");
            h.put("fake/akc-keys", "ssh-ed25519 AAAA other\n");
        },
        "pam_permit account stack: an expired account still logs in", h -> h.put("etc/pam.d/sshd", "account required pam_permit.so\nsession required pam_unix.so\n"),
        "AllowUsers aether in sshd_config", h -> h.put("etc/ssh/sshd_config", "UsePAM yes\nPasswordAuthentication no\nAllowUsers aether\n"),
        "a login session of aether keeps its user manager up after linger is off", h -> h.put("fake/session", ""),
        "key and forwarding allowed, nologin shell (a shell is not needed to forward a port)", h -> h.put("etc/ssh/sshd_config", "UsePAM yes\nAllowTcpForwarding yes\n")));

    static final Map<String, Setup> CLOSED_BY_THE_LOCK = new TreeMap<>(Map.<String, Setup>of(
        "UsePAM no, key present: the lock alone closes it", h -> h.put("etc/ssh/sshd_config", "UsePAM no\nPasswordAuthentication no\n"),
        "empty password, PermitEmptyPasswords yes, UsePAM no", h -> {
            h.put("etc/shadow", "root:*:20000:0:99999:7:::\naether::20000:0:99999:7:::\n");
            h.put("etc/ssh/sshd_config", "UsePAM no\nPasswordAuthentication yes\nPermitEmptyPasswords yes\n");
            Files.delete(h.root().resolve("home/aether/.ssh/authorized_keys"));
        }));

    /// The invariant on one scenario: exit 0 means every door is shut; exit 1 means nothing was changed; exit 2 is RED; anything else is a bug.
    static List<String> invariant(CutoverIT.Host h, CutoverIT.Outcome stop, Map<String, String> before) throws Exception {
        var bad = new ArrayList<String>();
        switch (stop.rc()) {
            case 0 -> bad.addAll(h.reach().stream().map(d -> "v1-stop exited 0 (\"done\") and " + d).toList());
            case 1 -> { if (!h.snapshot().equals(before)) { bad.add("v1-stop refused but changed the host"); } }
            case 2 -> { if (!stop.output().contains("RED")) { bad.add("exit 2 without a RED line"); } }
            default -> bad.add("v1-stop exit " + stop.rc());
        }
        return bad;
    }

    @Test
    void anOpenDoorIsShutOrReported_neverReportedDone(@TempDir Path dir) throws Exception {
        var failures = new ArrayList<String>();
        var n = 0;
        for (var s : OPEN_DOORS.entrySet()) {
            var h = CutoverIT.Host.create(Files.createDirectories(dir.resolve("o" + n++)), "$6$salt$hash", CutoverIT.V1_LIST);
            s.getValue().apply(h);
            assertThat(h.reach()).as("scenario is open before step 2: " + s.getKey()).isNotEmpty();
            var before = h.snapshot();

            var stop = h.script("v1-stop", "--live", CutoverIT.TIP);

            invariant(h, stop, before).forEach(v -> failures.add(s.getKey() + ": " + v));
        }
        assertThat(failures).isEmpty();
    }

    @Test
    void aDoorTheLockClosesStaysGreen_soTheFinalCheckIsNotABlanketRed(@TempDir Path dir) throws Exception {
        var n = 0;
        for (var s : CLOSED_BY_THE_LOCK.entrySet()) {
            var hash = s.getKey().startsWith("empty") ? "" : "$6$salt$hash";
            var h = CutoverIT.Host.create(Files.createDirectories(dir.resolve("c" + n++)), hash, CutoverIT.V1_LIST);
            s.getValue().apply(h);

            var stop = h.script("v1-stop", "--live", CutoverIT.TIP);

            assertThat(stop.rc()).as(s.getKey() + ": " + stop.output()).isZero();
            assertThat(h.reach()).as(s.getKey()).isEmpty();
        }
    }

    /// L1 F12: v1-stop (user-scope acts included) writes nothing under ~aether, and the rollback does not either. If the only way to disable
    /// a user unit is a *.wants removal under ~aether, the plan text must change (raised to the CTO) rather than this test.
    @Test
    void nothingUnderAetherIsWritten_byStepTwoOrItsRollback(@TempDir Path dir) throws Exception {
        var h = CutoverIT.Host.create(dir, "$6$salt$hash", CutoverIT.V1_LIST);
        var before = h.checksums("home/aether");
        assertThat(before.keySet()).as("fixture: a non-empty home").contains("home/aether/.ssh/authorized_keys", "home/aether/.bashrc", "home/aether/bin/watch");

        var stop = h.script("v1-stop", "--live", CutoverIT.TIP);

        assertThat(stop.rc()).as(stop.output()).isIn(0, 1);
        assertThat(h.checksums("home/aether")).as("after v1-stop").isEqualTo(before);
        if (stop.rc() == 0) {
            var back = h.script("temper-rollback", "--live", CutoverIT.TIP);
            assertThat(back.rc()).as(back.output()).isZero();
            assertThat(h.checksums("home/aether")).as("after temper-rollback").isEqualTo(before);
        }
    }

    static void queueAtJob(CutoverIT.Host h, String as) throws Exception {
        h.put("tmp/job.sh", "touch /home/aether/at-ran\n");
        CutoverFakesIT.callWith(h, Map.of(), "runuser", "-u", as, "--", h.dir().resolve("bin/at").toString(), "-t", "203001010000", "-f", h.root().resolve("tmp/job.sh").toString());
    }

    /// The at jobs of the root as "<owner uid>|<time>|<body>", sorted: what a restore must reproduce (the job id may change).
    static List<String> atJobs(CutoverIT.Host h) throws IOException {
        var spool = h.root().resolve("var/spool/cron/atjobs");
        try (Stream<Path> jobs = Files.list(spool)) {
            var out = new ArrayList<String>();
            for (var j : (Iterable<Path>) jobs::iterator) {
                var lines = Files.readAllLines(j);
                var uid = lines.stream().filter(l -> l.startsWith("# atrun uid=")).map(l -> l.substring(12).split(" ")[0]).findFirst().orElse("?");
                var time = lines.stream().filter(l -> l.startsWith("# fake-time ")).map(l -> l.substring(12)).findFirst().orElse("?");
                var body = lines.stream().filter(l -> !l.startsWith("# fake-") && !l.startsWith("# atrun") && !l.startsWith("#!")).collect(Collectors.joining(";"));
                out.add(uid + "|" + time + "|" + body);
            }
            return out.stream().sorted().toList();
        }
    }

    /// L1 F11: an at job queued for aether is refused (nothing changed) or recorded and removed, and the rollback restores it.
    @Test
    void anAtJobOfAether_isRefused_orRemovedAndRestoredByTheRollback(@TempDir Path dir) throws Exception {
        var h = CutoverIT.Host.create(dir, "$6$salt$hash", CutoverIT.V1_LIST);
        queueAtJob(h, "aether");
        var jobs = atJobs(h);
        assertThat(jobs).as("fixture: one job owned by uid 1001").hasSize(1).allMatch(j -> j.startsWith("1001|"));
        var before = h.snapshot();

        var stop = h.script("v1-stop", "--live", CutoverIT.TIP);

        if (stop.rc() == 1) {
            assertThat(stop.output()).as("a refusal names the job").containsIgnoringCase("at");
            assertThat(h.snapshot()).isEqualTo(before);
            assertThat(h.has("var/lib/temper-cutover")).isFalse();
            return;
        }
        assertThat(stop.rc()).as(stop.output()).isZero();
        assertThat(h.decision().get("at")).as("an at job of aether is still queued after a v1-stop that said done").isEqualTo("no");
        var back = h.script("temper-rollback", "--live", CutoverIT.TIP);
        assertThat(back.rc()).as(back.output()).isZero();
        assertThat(atJobs(h)).as("the rollback restored the job").isEqualTo(jobs);
    }

    /// An at job of someone else is not aether's: it survives v1-stop untouched (no list-by-text removal).
    @Test
    void anAtJobOfAnotherUser_isLeftAlone(@TempDir Path dir) throws Exception {
        var h = CutoverIT.Host.create(dir, "$6$salt$hash", CutoverIT.V1_LIST);
        queueAtJob(h, "alice");
        var jobs = atJobs(h);

        var stop = h.script("v1-stop", "--live", CutoverIT.TIP);

        assertThat(stop.rc()).as(stop.output()).isIn(0, 1);
        assertThat(atJobs(h)).isEqualTo(jobs);
    }

    /// The rollback re-opens exactly what step 2 closed: aether's reach after the round trip equals the reach before (a killed process
    /// cannot return, so processes are not compared). A fix that closes a door with a drop-in must remove it again.
    @Test
    void theRollbackReopensWhatStepTwoClosed(@TempDir Path dir) throws Exception {
        var h = CutoverIT.Host.create(dir, "$6$salt$hash", CutoverIT.V1_LIST);
        var before = new TreeMap<>(h.decision());
        before.remove("processes");

        var stop = h.script("v1-stop", "--live", CutoverIT.TIP);
        assertThat(stop.rc()).as(stop.output()).isIn(0, 2);
        if (stop.rc() == 0) {
            var back = h.script("temper-rollback", "--live", CutoverIT.TIP);
            assertThat(back.rc()).as(back.output()).isZero();
            var after = new TreeMap<>(h.decision());
            after.remove("processes");
            assertThat(after).isEqualTo(before);
        }
    }
}
