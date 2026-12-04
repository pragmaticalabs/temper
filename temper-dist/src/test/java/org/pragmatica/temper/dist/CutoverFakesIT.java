package org.pragmatica.temper.dist;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.assertThat;

/// Fidelity of the fake host tools in `ops/v2/cutover/test/fake-tool` (fixlist B6 round 1, item 9). Every cutover test stands on
/// these fakes, so each divergence from the real tool that hid a defect is pinned here: a check returns what the fake gets wrong
/// (empty = faithful), and [#everyFidelityCheckCanGoRed] rewrites one line of the fake per check and requires the check to turn red,
/// so a check that cannot fail is found. Honest limits, all [unverified: the model is written from man pages, no real host]:
/// sshd Match blocks, KbdInteractive, HostbasedAuthentication, GSSAPI, AuthorizedPrincipals, pam_access/pam_succeed_if, at.allow/deny,
/// cron.allow/deny, sudoers are not modelled; `sshd -T` ignores -C.
class CutoverFakesIT {
    @FunctionalInterface
    interface Check { List<String> run(CutoverIT.Host h) throws Exception; }

    static CutoverIT.Outcome call(CutoverIT.Host h, String tool, String... args) throws Exception { return callWith(h, Map.of(), tool, args); }

    static CutoverIT.Outcome callWith(CutoverIT.Host h, Map<String, String> env, String tool, String... args) throws Exception {
        var cmd = new ArrayList<String>(List.of("bash", h.dir().resolve("bin/" + tool).toString()));
        cmd.addAll(List.of(args));
        return h.run(cmd, env);
    }

    static void expect(List<String> bad, boolean ok, String what) { if (!ok) { bad.add(what); } }

    static final String MACHINE = "--machine=aether@.host";
    static final String UNIT_LINK = "home/aether/.config/systemd/user/default.target.wants/bb-watch.service";

    /// gpasswd: -d fails for a non-member, an unknown user or group (exit 3); -M validates every name; a refused call changes nothing.
    static List<String> gpasswd(CutoverIT.Host h) throws Exception {
        var bad = new ArrayList<String>();
        var before = h.get("etc/group");
        expect(bad, call(h, "gpasswd", "-d", "aether", "users").rc() != 0, "gpasswd -d on a non-member succeeded");
        expect(bad, call(h, "gpasswd", "-d", "ghost", "docker").rc() != 0, "gpasswd -d for an unknown user succeeded");
        expect(bad, call(h, "gpasswd", "-d", "aether", "nogroup").rc() != 0, "gpasswd -d on an unknown group succeeded");
        expect(bad, call(h, "gpasswd", "-a", "ghost", "docker").rc() != 0, "gpasswd -a for an unknown user succeeded");
        expect(bad, call(h, "gpasswd", "-M", "alice,ghost", "docker").rc() != 0, "gpasswd -M with an unknown member succeeded");
        expect(bad, h.get("etc/group").equals(before), "a refused gpasswd changed etc/group");
        var drop = call(h, "gpasswd", "-d", "aether", "docker");
        expect(bad, drop.rc() == 0 && h.get("etc/group").contains("docker:x:998:alice\n"), "gpasswd -d of a member did not leave the others: " + drop.output());
        expect(bad, call(h, "gpasswd", "-d", "aether", "docker").rc() != 0, "the second gpasswd -d of the same user succeeded");
        return bad;
    }

    /// usermod/passwd: -L prefixes "!", -U strips it and refuses to leave an empty hash, passwd -S reads P / NP / L.
    static List<String> accountLock(CutoverIT.Host h) throws Exception {
        var bad = new ArrayList<String>();
        call(h, "usermod", "-L", "aether");
        expect(bad, h.shadow(2).equals("!$6$salt$hash"), "usermod -L did not prefix the hash with '!': " + h.shadow(2));
        expect(bad, call(h, "passwd", "-S", "aether").output().contains(" L "), "passwd -S does not say L for a locked account");
        call(h, "usermod", "-U", "aether");
        expect(bad, h.shadow(2).equals("$6$salt$hash"), "usermod -U did not restore the hash: " + h.shadow(2));
        h.put("etc/shadow", "root:*:20000:0:99999:7:::\naether::20000:0:99999:7:::\n");
        expect(bad, call(h, "passwd", "-S", "aether").output().contains(" NP "), "passwd -S does not say NP for an empty hash");
        call(h, "usermod", "-L", "aether");
        var unlock = call(h, "usermod", "-U", "aether");
        expect(bad, unlock.rc() != 0 && h.shadow(2).equals("!"), "usermod -U left an empty hash instead of refusing (real usermod: passwordless account)");
        return bad;
    }

    /// systemctl --user: without --machine it reaches root's manager (down); with it only while aether's manager is up (linger or a session,
    /// plus a start-up latency); disable/enable of a user unit remove/make its *.wants link under ~aether; a plain disable leaves a /run link.
    static List<String> userManager(CutoverIT.Host h) throws Exception {
        var bad = new ArrayList<String>();
        expect(bad, call(h, "systemctl", "--user", "list-unit-files").rc() != 0, "systemctl --user without --machine reached aether's manager");
        var list = call(h, "systemctl", "--user", MACHINE, "list-unit-files");
        expect(bad, list.rc() == 0 && list.output().contains("bb-watch.service enabled"), "the --machine form does not list aether's units: " + list.output());
        expect(bad, !call(h, "systemctl", "list-unit-files").output().contains("bb-watch.service"), "the system manager lists a user unit");
        expect(bad, h.has(UNIT_LINK), "fixture: bb-watch has no wants link");
        call(h, "systemctl", "--user", MACHINE, "disable", "bb-watch.service");
        expect(bad, !h.has(UNIT_LINK), "systemctl --user disable left the *.wants link under ~aether");
        call(h, "systemctl", "--user", MACHINE, "enable", "bb-watch.service");
        expect(bad, h.has(UNIT_LINK), "systemctl --user enable made no *.wants link under ~aether");
        h.put("fake/units/system/bb-co-gc-run.service", CutoverIT.RUNTIME_UNIT);
        call(h, "systemctl", "disable", "bb-co-gc-run.service");
        expect(bad, call(h, "systemctl", "list-unit-files").output().contains("bb-co-gc-run.service enabled-runtime"), "a plain disable removed the /run link");
        call(h, "systemctl", "disable", "--runtime", "bb-co-gc-run.service");
        expect(bad, call(h, "systemctl", "list-unit-files").output().contains("bb-co-gc-run.service disabled"), "disable --runtime left the /run link");
        call(h, "loginctl", "disable-linger", "aether");
        expect(bad, call(h, "systemctl", "--user", MACHINE, "list-unit-files").rc() != 0, "the manager answers with linger off and no session");
        h.put("fake/um-latency", "2\n");
        call(h, "loginctl", "enable-linger", "aether");
        var tries = new ArrayList<Integer>();
        for (var i = 0; i < 3; i++) { tries.add(call(h, "systemctl", "--user", MACHINE, "list-unit-files").rc()); }
        expect(bad, tries.get(0) != 0 && tries.get(1) != 0 && tries.get(2) == 0, "the manager did not need two failed attempts after enable-linger: " + tries);
        return bad;
    }

    static void expectDecision(List<String> bad, CutoverIT.Host h, String key, String want, String when) throws Exception {
        var got = h.decision().get(key);
        expect(bad, want.equals(got), when + ": " + key + " is " + got + ", the real host says " + want);
    }

    /// The sshd/PAM/cron/at/systemd decision for aether (`ssh-decision`, the ground truth the S1 check is tested against).
    static List<String> reachDecision(CutoverIT.Host h) throws Exception {
        var bad = new ArrayList<String>();
        var cfg = "etc/ssh/sshd_config";
        for (var k : List.of("ssh-key-auth", "ssh-session", "ssh-forward", "cron", "user-manager", "system-units", "processes")) { expectDecision(bad, h, k, "yes", "v1 running"); }
        expectDecision(bad, h, "ssh-password-auth", "no", "PasswordAuthentication no");
        expectDecision(bad, h, "at", "no", "no job queued");
        expect(bad, call(h, "sshd", "-T").output().contains("usepam yes"), "sshd -T does not print the effective config");
        call(h, "usermod", "-L", "aether");
        expectDecision(bad, h, "ssh-key-auth", "yes", "locked account, key present, UsePAM yes (pam_unix account does not read the lock)");
        h.put(cfg, "UsePAM no\nPasswordAuthentication no\n");
        expectDecision(bad, h, "ssh-key-auth", "no", "locked account, UsePAM no");
        h.put(cfg, "UsePAM yes\nPasswordAuthentication no\n");
        call(h, "usermod", "-e", "1970-01-02", "aether");
        expectDecision(bad, h, "ssh-key-auth", "no", "expired account, UsePAM yes (pam_unix account)");
        h.put("etc/pam.d/sshd", "account required pam_permit.so\n");
        expectDecision(bad, h, "ssh-key-auth", "yes", "expired account, pam_permit first");
        h.put("etc/pam.d/sshd", "account required pam_unix.so\n");
        call(h, "usermod", "-e", "-1", "aether");
        h.put("etc/ssh/sshd_config.d/10-deny.conf", "DenyUsers aether\n");
        expectDecision(bad, h, "ssh-key-auth", "no", "DenyUsers aether");
        Files.delete(h.root().resolve("etc/ssh/sshd_config.d/10-deny.conf"));
        h.put(cfg, "UsePAM yes\nAllowUsers aether\nDenyUsers aether\n");
        expectDecision(bad, h, "ssh-key-auth", "no", "AllowUsers aether and DenyUsers aether (a deny always wins)");
        h.put(cfg, "UsePAM yes\nAllowUsers alice\n");
        expectDecision(bad, h, "ssh-key-auth", "no", "AllowUsers without aether");
        call(h, "loginctl", "disable-linger", "aether");
        expectDecision(bad, h, "user-manager", "no", "linger off, no session");
        h.put("fake/session", "");
        expectDecision(bad, h, "user-manager", "yes", "linger off but a login session is open");
        call(h, "loginctl", "terminate-user", "aether");
        expectDecision(bad, h, "user-manager", "no", "terminate-user closed the session");
        h.put(cfg, "UsePAM yes\nAllowTcpForwarding no\n");
        expectDecision(bad, h, "ssh-forward", "no", "AllowTcpForwarding no");
        expectDecision(bad, h, "ssh-session", "yes", "AllowTcpForwarding no");
        Files.delete(h.root().resolve("home/aether/.ssh/authorized_keys"));
        expectDecision(bad, h, "ssh-key-auth", "no", "no authorized key");
        h.put(cfg, "UsePAM yes\nAuthorizedKeysCommand /usr/local/bin/keys\n");
        h.put("fake/akc-keys", "ssh-ed25519 AAAA other\n");
        expectDecision(bad, h, "ssh-key-auth", "yes", "a key from AuthorizedKeysCommand");
        call(h, "usermod", "-s", "/usr/sbin/nologin", "aether");
        expectDecision(bad, h, "ssh-forward", "yes", "nologin shell (a shell is not needed to forward a port)");
        h.put("tmp/job.sh", "touch x\n");
        var job = h.root().resolve("tmp/job.sh").toString();
        call(h, "at", "-t", "203001010000", "-f", job);
        expectDecision(bad, h, "at", "no", "a job queued by root");
        callWith(h, Map.of(), "runuser", "-u", "aether", "--", h.dir().resolve("bin/at").toString(), "-t", "203001010000", "-f", job);
        expectDecision(bad, h, "at", "yes", "a job queued as aether");
        expect(bad, call(h, "atq").output().contains("aether"), "atq does not list the job under aether");
        call(h, "atrm", "2");
        expectDecision(bad, h, "at", "no", "the job removed");
        call(h, "crontab", "-u", "aether", "-r");
        expectDecision(bad, h, "cron", "no", "crontab removed");
        call(h, "pkill", "-U", "aether");
        expectDecision(bad, h, "processes", "no", "pkill ran");
        for (var u : List.of("temper-controller.service", "kiln.service", "temper-alarm.timer", "temper-alarm.service", "bb-co-gc.timer", "bb-co-gc-run.service")) {
            call(h, "systemctl", "stop", u);
            call(h, "systemctl", "disable", u);
        }
        expectDecision(bad, h, "system-units", "no", "every unit of aether off (ssh.service, cron.service stay on and are root's)");
        h.put("fake/units/system/svc.service", "enabled=static\nactive=inactive\nuser=1001\nexec=/usr/bin/true\nwd=\ntriggers=\n");
        h.put("fake/units/system/t.timer", "enabled=enabled\nactive=active\nuser=root\nexec=/usr/bin/true\nwd=\ntriggers=svc.service\n");
        expectDecision(bad, h, "system-units", "yes", "a timer whose static service has User=1001");
        Files.delete(h.root().resolve("fake/units/system/t.timer"));
        expectDecision(bad, h, "system-units", "no", "the timer removed");
        h.put("fake/units/system/drop.service", "enabled=enabled\nactive=active\nuser=root\ndropin-user=aether\nexec=/usr/bin/true\nwd=\ntriggers=\n");
        expectDecision(bad, h, "system-units", "yes", "a drop-in User=aether over a root unit");
        h.put("fake/units/system/user@1001.service", "enabled=static\nactive=active\nuser=root\nexec=/usr/lib/systemd/systemd --user\nwd=\ntriggers=\n");
        expectDecision(bad, h, "user-service", "yes", "user@1001.service active");
        call(h, "loginctl", "disable-linger", "aether");
        expectDecision(bad, h, "user-service", "no", "linger off, no session: logind stops user@1001");
        h.put("fake/session", "");
        call(h, "loginctl", "enable-linger", "aether");
        call(h, "loginctl", "disable-linger", "aether");
        expectDecision(bad, h, "user-service", "yes", "linger off but a session keeps user@1001");
        call(h, "loginctl", "terminate-user", "aether");
        expectDecision(bad, h, "user-service", "no", "terminate-user");
        h.put("etc/sudoers.d/x", "x ALL=(aether) NOPASSWD: ALL\n");
        expectDecision(bad, h, "sudo-as-aether", "yes", "a sudoers Runas (aether) line");
        h.put("etc/sudoers.d/x", "# x ALL=(aether) NOPASSWD: ALL\nx ALL=(alice) ALL\n");
        expectDecision(bad, h, "sudo-as-aether", "no", "a commented line and a Runas of someone else");
        h.put("etc/polkit-1/rules.d/50-x.rules", "polkit.addRule(function(a, s) { if (s.user == \"x\" && a.lookup(\"user\") == \"aether\") return polkit.Result.YES; });\n");
        expectDecision(bad, h, "polkit-as-aether", "yes", "a polkit rule granting x the right to act as aether");
        h.put("etc/polkit-1/rules.d/50-x.rules", "// aether Result.YES\n");
        expectDecision(bad, h, "polkit-as-aether", "no", "a commented polkit rule");
        return bad;
    }

    /// pkill/pgrep exit 1 when nothing matched; crontab -u needs root and says "no crontab for" when none; docker keeps the retry count,
    /// reports paused/restarting, refuses to rm a running container, and cannot start temper-pg while temper2-pg holds port 55432.
    static List<String> hostTools(CutoverIT.Host h) throws Exception {
        var bad = new ArrayList<String>();
        expect(bad, call(h, "pkill", "-U", "aether").rc() == 0 && !h.has("fake/procs"), "pkill with a process did not exit 0 and kill it");
        expect(bad, call(h, "pkill", "-U", "aether").rc() == 1, "pkill with nothing to kill did not exit 1");
        expect(bad, call(h, "pgrep", "-U", "aether").rc() == 1, "pgrep with nothing did not exit 1");
        h.put("fake/uid", "1001\n");
        expect(bad, call(h, "crontab", "-u", "aether", "-l").rc() != 0, "crontab -u worked for a non-root caller");
        h.put("fake/uid", "0\n");
        expect(bad, call(h, "crontab", "-u", "aether", "-r").rc() == 0, "crontab -u -r failed for root");
        var again = call(h, "crontab", "-u", "aether", "-r");
        expect(bad, again.rc() != 0 && again.output().contains("no crontab for aether"), "crontab -r with none did not fail with 'no crontab for': " + again.output());
        expect(bad, call(h, "crontab", "-u", "aether", "-l").rc() != 0, "crontab -l with none succeeded");
        call(h, "docker", "update", "--restart=on-failure:5", "kiln-pg");
        var inspect = "{{.HostConfig.RestartPolicy.Name}} {{.HostConfig.RestartPolicy.MaximumRetryCount}}";
        expect(bad, call(h, "docker", "inspect", "-f", inspect, "kiln-pg").output().trim().equals("on-failure 5"), "docker update --restart=on-failure:5 lost its count");
        call(h, "docker", "update", "--restart=no", "kiln-pg");
        expect(bad, call(h, "docker", "inspect", "-f", inspect, "kiln-pg").output().trim().equals("no 0"), "docker update --restart=no kept a count");
        h.put("fake/containers/temper2-pg", "status=running\npolicy=no\nretries=0\n");
        call(h, "docker", "stop", "temper-pg");
        expect(bad, call(h, "docker", "start", "temper-pg").rc() != 0, "temper-pg started while temper2-pg holds port 55432");
        call(h, "docker", "stop", "temper2-pg");
        expect(bad, call(h, "docker", "start", "temper-pg").rc() == 0, "temper-pg did not start once temper2-pg stopped");
        h.put("fake/containers/grafana", "status=paused\npolicy=always\nretries=0\n");
        expect(bad, call(h, "docker", "inspect", "-f", "{{.State.Status}}", "grafana").output().trim().equals("paused"), "docker inspect does not report paused");
        expect(bad, call(h, "docker", "rm", "kiln-pg").rc() != 0, "docker rm removed a running container without -f");
        expect(bad, call(h, "docker", "rm", "-f", "kiln-pg").rc() == 0 && !h.has("fake/containers/kiln-pg"), "docker rm -f did not remove the container");
        return bad;
    }

    record Probe(String name, String tool, String from, String to, boolean all, Check check) {}

    static final List<Probe> PROBES = List.of(
        new Probe("gpasswd -d accepts a non-member", "gpasswd", "END{exit !ok}", "END{exit 0}", false, CutoverFakesIT::gpasswd),
        new Probe("gpasswd -M accepts an unknown member", "gpasswd", "user_exists \"$m\" ||", "true ||", false, CutoverFakesIT::gpasswd),
        new Probe("gpasswd -a accepts an unknown user", "gpasswd", "user_exists \"$2\" ||", "true ||", true, CutoverFakesIT::gpasswd),
        new Probe("usermod -U leaves an empty hash", "usermod", "[ -n \"$h\" ] ||", "true ||", false, CutoverFakesIT::accountLock),
        new Probe("systemctl --user ignores --machine", "systemctl", "[ \"$machine\" = \"aether@.host\" ] ||", "true ||", false, CutoverFakesIT::userManager),
        new Probe("the user manager is always up", "systemctl", "um_up ||", "true ||", false, CutoverFakesIT::userManager),
        new Probe("user disable keeps the wants link", "systemctl", "rm -f \"$wants/$1\"", "true", false, CutoverFakesIT::userManager),
        new Probe("plain disable clears the /run link", "systemctl", "else [ \"$e\" != enabled ] || setv \"$u\" enabled disabled", "else setv \"$u\" enabled disabled", false, CutoverFakesIT::userManager),
        new Probe("AllowUsers overrides DenyUsers", "ssh-decision", "[ $denied = no ]; then denied=yes;", "true; then denied=yes;", false, CutoverFakesIT::reachDecision),
        new Probe("terminate-user keeps the session", "loginctl", "terminate-user) rm -f \"$F/session\";", "terminate-user) ", false, CutoverFakesIT::reachDecision),
        new Probe("logind keeps user@ up with linger off", "loginctl", "user_svc inactive; fi;;", "fi;;", false, CutoverFakesIT::reachDecision),
        new Probe("sudoers Runas ignored", "ssh-decision", "sd=yes", "sd=no", false, CutoverFakesIT::reachDecision),
        new Probe("polkit rules ignored", "ssh-decision", "pk=yes", "pk=no", false, CutoverFakesIT::reachDecision),
        new Probe("user@ state ignored", "ssh-decision", "us=yes", "us=no", false, CutoverFakesIT::reachDecision),
        new Probe("PAM account ignored", "ssh-decision", "if [ \"$usepam\" = yes ]; then acct=$pam_ok;", "if false; then acct=$pam_ok;", false, CutoverFakesIT::reachDecision),
        new Probe("AuthorizedKeysCommand ignored", "ssh-decision", "akc=$(cfg authorizedkeyscommand none)", "akc=none", false, CutoverFakesIT::reachDecision),
        new Probe("at queue ignored", "ssh-decision", "at=yes", "at=no", false, CutoverFakesIT::reachDecision),
        new Probe("numeric User= not resolved", "ssh-decision", "[ \"$u\" = \"$uid\" ] ||", "false ||", false, CutoverFakesIT::reachDecision),
        new Probe("a timer's service not followed", "ssh-decision", "if [ -f \"$F/units/system/$t\" ] && runs_as \"$t\" && on \"$n\"; then su=yes; fi;;", ":;;", false, CutoverFakesIT::reachDecision),
        new Probe("drop-in User= ignored", "ssh-decision", "u=$(getv \"$d\" dropin-user); [ -n \"$u\" ] ||", "u=; [ -n \"$u\" ] ||", false, CutoverFakesIT::reachDecision),
        new Probe("pkill exits 0 with nothing", "pkill", "[ -e \"$F/procs\" ] || exit 1", "true", false, CutoverFakesIT::hostTools),
        new Probe("crontab -u needs no root", "crontab", "[ \"$(caller_uid)\" != 0 ]", "false", false, CutoverFakesIT::hostTools),
        new Probe("crontab -r with none succeeds", "crontab", "r) [ -f \"$spool\" ] ||", "r) true ||", false, CutoverFakesIT::hostTools),
        new Probe("docker update drops the count", "docker", "setv \"$c\" retries \"${pol#*:}\"", "setv \"$c\" retries 0", false, CutoverFakesIT::hostTools),
        new Probe("docker ignores the port clash", "docker", "[ \"$2\" = temper-pg ] &&", "[ \"$2\" = none ] &&", false, CutoverFakesIT::hostTools),
        new Probe("docker rm removes a running container", "docker", "[ \"$force\" = 1 ] ||", "true ||", false, CutoverFakesIT::hostTools));

    @Test
    void theFakesBehaveAsTheRealToolsDoWhereItMattered(@TempDir Path dir) throws Exception {
        var bad = new ArrayList<String>();
        var n = 0;
        for (var c : List.<Check>of(CutoverFakesIT::gpasswd, CutoverFakesIT::accountLock, CutoverFakesIT::userManager, CutoverFakesIT::reachDecision, CutoverFakesIT::hostTools)) {
            var h = CutoverIT.Host.create(Files.createDirectories(dir.resolve("h" + n++)), "$6$salt$hash", CutoverIT.V1_LIST);
            bad.addAll(c.run(h));
        }
        assertThat(bad).isEmpty();
    }

    /// The instrument check: each check goes red against a fake with one line of its logic rewritten, and the rewrite really changed the file.
    @Test
    void everyFidelityCheckCanGoRed(@TempDir Path dir) throws Exception {
        var survivors = new ArrayList<String>();
        var n = 0;
        for (var p : PROBES) {
            var h = CutoverIT.Host.create(Files.createDirectories(dir.resolve("m" + n++)), "$6$salt$hash", CutoverIT.V1_LIST);
            var tool = h.dir().resolve("bin/" + p.tool());
            var text = Files.readString(tool);
            var mutated = p.all() ? text.replace(p.from(), p.to()) : text.replaceFirst(java.util.regex.Pattern.quote(p.from()), java.util.regex.Matcher.quoteReplacement(p.to()));
            assertThat(mutated).as("the probe '" + p.name() + "' must change " + p.tool()).isNotEqualTo(text);
            Files.writeString(tool, mutated);
            if (p.check().run(h).isEmpty()) { survivors.add(p.name()); }
        }
        assertThat(survivors).as("fidelity checks that stayed green against a broken fake").isEmpty();
    }
}
