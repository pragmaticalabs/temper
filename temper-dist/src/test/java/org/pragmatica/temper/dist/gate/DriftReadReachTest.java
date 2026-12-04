package org.pragmatica.temper.dist.gate;

import java.nio.file.Files;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;


/// B4 fix round 1 (R, items 1-2): the reach closure. The invariant: the principals that can act as root, as temper, or reach v2's
/// resources are exactly {root, temper}, and aether can neither authenticate nor have anything run as it. Each arm plants ONE edge of
/// the closure (a sudo runas, a group, an at job, a key, an NSS source, a unit's exec path) and the AETHER class must read red naming
/// it; each control plants the same shape with an edge that reaches nothing and must read green. The edges are planted in every form
/// a reader may take (`sudo -l -U <user>` answer and `/etc/sudoers.d`, `id -G` answer and `/etc/group`), so the tests do not choose
/// the reader.
class DriftReadReachTest {
    private static final String UNITS = "ssh.service loaded active running OpenBSD Secure Shell server\n";
    private static final String KEY = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIPlaceholderPlaceholderPlaceholder1234 k\n";

    private DriftFixture box;

    @BeforeEach
    void aHostWithItsBaseline() throws Exception {
        box = DriftFixture.create();
        assertThat(Files.getAttribute(box.base, "unix:uid")).as("the test user must not be root").isNotEqualTo(0);
        box.takeBaseline();
    }

    @AfterEach
    void removeTheHost() throws Exception {
        box.close();
    }

    // ---- helpers ----------------------------------------------------------------------------------------------
    private static String verdict(GateScripts.Out out, String cls) {
        return out.out()
                  .lines()
                  .filter(l -> l.startsWith(cls + " "))
                  .map(l -> l.substring(cls.length() + 1))
                  .findFirst()
                  .orElse("MISSING");
    }

    /// The `  red:` / `  unread:` / `  note:` lines printed under the class line.
    private static String lines(GateScripts.Out out, String cls) {
        var sb = new StringBuilder();
        var in = false;

        for (var line : out.out().lines().toList()) {
            if (line.startsWith(cls + " ")) {
                in = true;
            } else if (in && line.startsWith("  ")) {
                sb.append(line).append('\n');
            } else {
                in = false;
            }
        }
        return sb.toString();
    }

    /// AETHER red, exit 82, and the red lines of the class name every token (the path of the reach, not only the verdict).
    private static void aetherRedNaming(GateScripts.Out out, String... tokens) {
        assertThat(out.rc()).as("rc of\n%s%s", out.out(), out.err()).isEqualTo(82);
        assertThat(verdict(out, "AETHER")).as(out.out()).isEqualTo("red");
        for (var token : tokens) {
            assertThat(lines(out, "AETHER")).as("the red lines of AETHER name %s:\n%s", token, out.out()).contains(token);
        }
    }

    private static void allGreen(GateScripts.Out out) {
        assertThat(out.rc()).as("rc of\n%s%s", out.out(), out.err()).isZero();
        assertThat(verdict(out, "AETHER")).as(out.out()).isEqualTo("green");
    }

    /// A user `name` (locked, nologin-less /bin/sh) with uid=gid=`uid`, answering `id` with `groups` (names, own first) and `id -G`.
    private void user(String name, int uid, String groupNames, String groupIds) throws Exception {
        box.mutate(() -> {
            box.put("etc/passwd", Files.readString(box.root.resolve("etc/passwd")) + "%1$s:x:%2$d:%2$d::/home/%1$s:/bin/sh\n".formatted(name, uid));
            box.put("etc/group", Files.readString(box.root.resolve("etc/group")) + "%s:x:%d:\n".formatted(name, uid));
            box.put("etc/shadow", Files.readString(box.root.resolve("etc/shadow")) + "%s:!:19000:0:99999:7:::\n".formatted(name));
        });
        box.answer("id." + name, groupNames + "\n");
        box.answer("idn." + name, groupIds + "\n");
    }

    /// The group `name`/`gid` with exactly these members in `/etc/group` (replacing a line of that name).
    private void group(String name, int gid, String members) throws Exception {
        box.mutate(() -> {
            var kept = Files.readString(box.root.resolve("etc/group"))
                            .lines()
                            .filter(l -> !l.startsWith(name + ":"))
                            .toList();

            box.put("etc/group", String.join("\n", kept) + "\n%s:x:%d:%s\n".formatted(name, gid, members));
        });
    }

    /// `user` may run `rule` (a `sudo -l -U` answer line, and the sudoers.d line the same rule is written as).
    private void sudo(String user, String rule) throws Exception {
        box.answer("sudoU." + user, "User %s may run the following commands on h:\n    %s\n".formatted(user, rule));
        var runas = rule.substring(rule.indexOf('(') + 1, rule.indexOf(')'));
        var rest = rule.substring(rule.indexOf(')') + 1).strip();

        box.mutate(() -> box.put("etc/sudoers.d/" + user, "%s ALL=(%s) %s\n".formatted(user, runas, rest)));
    }

    private void aUnit(String id, String properties) throws Exception {
        box.answer("units", box.log("units") + id + " loaded active running x\n");
        box.answer("show", box.log("show") + "Id=" + id + "\n" + properties + "\n\n");
    }

    // ---- 1. sudo runas, negations: "may run as anyone outside the excluded set" -------------------------------
    @ParameterizedTest
    @ValueSource(strings = {"(ALL, !root, !temper) NOPASSWD: ALL", "(ALL, !#0, !#2001) NOPASSWD: ALL", "(ALL, !root, !temper) ALL"})
    void aether_sudoAsAnyoneButTheNamedExclusions_isRed(String rule) throws Exception {
        box.answer("sudoU.aether", "User aether may run the following commands on h:\n    " + rule + "\n");

        aetherRedNaming(box.compare());
    }

    // ---- 2. a runas principal that is itself in a root-equivalent group ---------------------------------------------
    @ParameterizedTest
    @ValueSource(strings = {"docker:998", "disk:6", "lxd:110", "sudo:27", "adm:4"})
    void aether_sudoAsAPrincipalInARootEquivalentGroup_isRed(String named) throws Exception {
        var name = named.split(":")[0];
        var gid = Integer.parseInt(named.split(":")[1]);

        user("ops", 3001, "ops " + name, "3001 " + gid);
        group(name, gid, "ops");
        sudo("aether", "(ops) ALL");

        aetherRedNaming(box.compare(), "ops", name);
    }

    @Test
    void aether_sudoAsAPrincipalInAnOtherGroup_isGreen() throws Exception {
        user("ops", 3001, "ops systemd-journal", "3001 997");
        group("systemd-journal", 997, "ops");
        sudo("aether", "(ops) ALL");

        allGreen(box.compare());
    }

    // ---- 3. transitive: a runas principal that itself reaches root, temper or a root-equivalent group ----------------
    @ParameterizedTest
    @ValueSource(strings = {"(root) NOPASSWD: ALL", "(temper) ALL", "(ALL) ALL"})
    void aether_sudoAsAPrincipalThatItselfRunsAsRootOrTemper_isRed(String ops) throws Exception {
        user("ops", 3001, "ops", "3001");
        sudo("ops", ops);
        sudo("aether", "(ops) ALL");

        aetherRedNaming(box.compare(), "ops");
    }

    @Test
    void aether_threeHopsToDocker_isRed_theChainEndingNowhereIsNot() throws Exception {
        user("a", 3001, "a", "3001");
        user("b", 3002, "b", "3002");
        sudo("aether", "(a) ALL");
        sudo("a", "(b) ALL");
        allGreen(box.compare());

        user("c", 3003, "c docker", "3003 998");
        group("docker", 998, "c");
        sudo("b", "(c) ALL");

        aetherRedNaming(box.compare(), "a", "b", "c");
    }

    // ---- 4. another principal that can run as aether ---------------------------------------------------------------
    @ParameterizedTest
    @ValueSource(strings = {"(aether) ALL", "(aether) NOPASSWD: /bin/true", "(aether : aether) ALL"})
    void anotherPrincipalThatMayRunAsAether_isRed(String rule) throws Exception {
        user("x", 3001, "x", "3001");
        sudo("x", rule);

        aetherRedNaming(box.compare(), "x");
    }

    @Test
    void anotherPrincipalThatMayRunAsSomeoneElse_isGreen() throws Exception {
        user("x", 3001, "x", "3001");
        user("daemonlike", 3002, "daemonlike", "3002");
        sudo("x", "(daemonlike) ALL");

        allGreen(box.compare());
    }

    // ---- 4b. polkit: a rule that lets a non-root principal act as root or as aether (C-BB6-USERUNITS names it a door) ----
    /// Guess G-B4-8 (what settles it: the lane-B design): the edge is read from the rule files of `/etc/polkit-1/rules.d`, which
    /// grant by user, by group or to everyone; `pkcheck` needs a pid of the principal, which a closure over principals does not have.
    @ParameterizedTest
    @ValueSource(strings = {"if (subject.user == \"x\") { return polkit.Result.YES; }",
                            "if (subject.isInGroup(\"x\")) { return polkit.Result.YES; }",
                            "if (action.id == \"org.freedesktop.systemd1.manage-units\" && subject.user == \"x\") { return polkit.Result.YES; }",
                            "return polkit.Result.YES;"})
    void aPolkitRuleThatGrantsANonRootPrincipal_isRed(String body) throws Exception {
        user("x", 3001, "x", "3001");
        box.mutate(() -> box.put("etc/polkit-1/rules.d/50-x.rules", "polkit.addRule(function(action, subject) {\n    %s\n});\n".formatted(body)));

        aetherRedNaming(box.compare(), "polkit");
    }

    @ParameterizedTest
    @ValueSource(strings = {"if (subject.user == \"x\") { return polkit.Result.NO; }",
                            "if (subject.user == \"x\") { return polkit.Result.AUTH_ADMIN; }",
                            "if (subject.user == \"root\") { return polkit.Result.YES; }"})
    void aPolkitRuleThatDeniesOrAsksForAnAdministrator_orGrantsRoot_isGreen(String body) throws Exception {
        user("x", 3001, "x", "3001");
        box.mutate(() -> box.put("etc/polkit-1/rules.d/50-x.rules", "polkit.addRule(function(action, subject) {\n    %s\n});\n".formatted(body)));

        allGreen(box.compare());
    }

    @Test
    void aPolkitRulesDirectoryThatCannotBeRead_isUnread_neverGreen() throws Exception {
        box.mutate(() -> box.put("etc/polkit-1/rules.d/50-x.rules", "polkit.addRule(function(action, subject) { return polkit.Result.NO; });\n"));
        box.chmod("000", "etc/polkit-1/rules.d");
        try {
            var out = box.compare();

            assertThat(verdict(out, "AETHER")).as(out.out()).isEqualTo("unread");
        } finally {
            box.chmod("755", "etc/polkit-1/rules.d");
        }
    }

    // ---- 5. root-equivalent groups of aether's own ----------------------------------------------------------------------
    @ParameterizedTest
    @ValueSource(strings = {"disk:6", "lxd:110", "sudo:27", "adm:4"})
    void aether_inARootEquivalentGroup_isRed(String named) throws Exception {
        var name = named.split(":")[0];
        var gid = Integer.parseInt(named.split(":")[1]);

        group(name, gid, "aether");
        box.answer("id.aether", "aether " + name + "\n");
        box.answer("idn.aether", "2002 " + gid + "\n");

        aetherRedNaming(box.compare(), name);
    }

    @Test
    void aether_withDiskAsItsPrimaryGroup_isRed() throws Exception {
        group("disk", 6, "");
        box.mutate(() -> box.put("etc/passwd",
                                 Files.readString(box.root.resolve("etc/passwd")).replace("aether:x:2002:2002", "aether:x:2002:6")));
        box.answer("idn.aether", "6\n");

        aetherRedNaming(box.compare(), "disk");
    }

    @Test
    void aether_withARunningProcessHoldingDisk_isRed() throws Exception {
        group("disk", 6, "");
        box.mutate(() -> box.process(300,
                                     2002,
                                     "2002 6",
                                     "0000000000000000",
                                     "/system.slice/x.service",
                                     "user:[4026531837]"));

        aetherRedNaming(box.compare(), "disk");
    }

    // ---- 6. cron and at ------------------------------------------------------------------------------------------------
    @Test
    void aether_withAnAtJob_isRed_anAtJobOfAnotherUserIsNot() throws Exception {
        box.answer("atq", "7\tFri Dec  4 10:00:00 2026 a daemon\n");
        allGreen(box.compare());
        box.answer("atq", "7\tFri Dec  4 10:00:00 2026 a daemon\n8\tFri Dec  4 11:00:00 2026 a aether\n");

        aetherRedNaming(box.compare(), "8");
    }

    @Test
    void aether_withACrontab_isRed_aCrontabOfAnotherUserIsNot() throws Exception {
        box.mutate(() -> box.put("var/spool/cron/crontabs/daemon", "* * * * * /bin/true\n"));
        allGreen(box.compare());
        box.mutate(() -> box.put("var/spool/cron/crontabs/aether", "* * * * * /bin/true\n"));

        aetherRedNaming(box.compare(), "crontab");
    }

    // ---- 7. unit and timer: a timer that starts a unit of aether's --------------------------------------------------------
    @Test
    void aether_aTimerThatStartsAUnitOfAether_isRed_aTimerThatIsOffIsNot() throws Exception {
        box.answer("units", UNITS + "a.service loaded inactive dead x\n");
        box.answer("show",
                   "Id=a.service\nUser=aether\nActiveState=inactive\nUnitFileState=static\nTriggeredBy=t.timer\nFragmentPath=/etc/systemd/system/a.service\n\n");
        aUnit("t.timer",
              "ActiveState=inactive\nUnitFileState=disabled\nUnit=a.service\nTriggers=a.service\nFragmentPath=/etc/systemd/system/t.timer");
        allGreen(box.compare());

        box.answer("units", UNITS + "a.service loaded inactive dead x\n");
        box.answer("show",
                   "Id=a.service\nUser=aether\nActiveState=inactive\nUnitFileState=static\nTriggeredBy=t.timer\nFragmentPath=/etc/systemd/system/a.service\n\n");
        aUnit("t.timer",
              "ActiveState=active\nUnitFileState=enabled\nUnit=a.service\nTriggers=a.service\nFragmentPath=/etc/systemd/system/t.timer");

        aetherRedNaming(box.compare(), "a.service");
    }

    // ---- 8. authentication state: a key in ~aether/.ssh/authorized_keys while the account can authenticate -------------------------
    private void sshd(String config) throws Exception {
        box.mutate(() -> box.put("etc/ssh/sshd_config", config));
    }

    private void keyFile(String content) throws Exception {
        box.mutate(() -> box.put("home/aether/.ssh/authorized_keys", content));
    }

    @ParameterizedTest
    @ValueSource(strings = {KEY, "command=\"/bin/true\",no-pty " + KEY, "# a comment\n" + KEY})
    void aether_withAKeyInAuthorizedKeys_whileTheAccountCanAuthenticate_isRed(String content) throws Exception {
        sshd("PubkeyAuthentication yes\nUsePAM yes\n");
        keyFile(content);

        aetherRedNaming(box.compare(), "authorized_keys");
    }

    @Test
    void aether_withNoKey_orAnEmptyOrCommentOnlyFile_isGreen() throws Exception {
        sshd("PubkeyAuthentication yes\nUsePAM yes\n");
        allGreen(box.compare());
        keyFile("");
        allGreen(box.compare());
        keyFile("# no key\n\n");
        allGreen(box.compare());
    }

    /// GUESS G-B4-1: a `DenyUsers aether` in sshd_config means the account cannot authenticate, so the key is inert.
    @Test
    void aether_withAKeyAndADenyUsersForIt_isGreen_guess() throws Exception {
        sshd("PubkeyAuthentication yes\nUsePAM yes\nDenyUsers aether\n");
        keyFile(KEY);

        allGreen(box.compare());
    }

    @Test
    void aether_withAKeyFileThatCannotBeRead_isUnread_neverGreen() throws Exception {
        sshd("PubkeyAuthentication yes\nUsePAM yes\n");
        keyFile(KEY);
        box.chmod("000", "home/aether/.ssh/authorized_keys");
        var out = box.compare();

        assertThat(out.rc()).as(out.out()).isEqualTo(83);
        assertThat(verdict(out, "AETHER")).as(out.out()).isEqualTo("unread");
        assertThat(lines(out, "AETHER")).contains("authorized_keys");
    }

    // ---- 9. NSS: absence is decided by name AND uid, in every source -----------------------------------------------------------
    /// aether is in no local file; `record` is what `getent passwd aether` and `getent passwd 2002` answer (null: not found, rc 2).
    private void aetherOnlyInAnotherNssSource(String record) throws Exception {
        box.mutate(() -> {
            box.put("etc/passwd", "root:x:0:0::/root:/bin/sh\ntemper:x:2001:2001::/home/temper:/bin/sh\ntpc:x:2999:2999::/home/tpc:/bin/sh\n");
            box.put("etc/shadow", "root:*:19000:0:99999:7:::\ntemper:!:19000:0:99999:7:::\ntpc:!:19000:0:99999:7:::\n");
            box.put("etc/nsswitch.conf", "passwd: files sss\nshadow: files sss\ngroup: files sss\n");
        });
        if (record != null) {
            box.answer("getent.passwd.aether", record + "\n");
            box.answer("getent.passwd.2002", record + "\n");
        }
    }

    @Test
    void aether_absentFromPasswd_butPresentByNameAndUidInAnotherNssSourceWithALoginShell_isRed() throws Exception {
        aetherOnlyInAnotherNssSource("aether:*:2002:2002::/home/aether:/bin/bash");

        aetherRedNaming(box.compare(), "aether");
    }

    @Test
    void aether_absentFromEverySource_isGreen() throws Exception {
        aetherOnlyInAnotherNssSource(null);
        var out = box.compare();

        assertThat(verdict(out, "AETHER")).as(out.out()).isEqualTo("green");
    }

    @Test
    void aether_absentFromPasswd_whenTheOtherSourceCannotBeAsked_isUnread_neverGreen() throws Exception {
        aetherOnlyInAnotherNssSource(null);
        box.tool("getent", "echo 'Enumeration not supported' >&2; exit 1");
        var out = box.compare();

        assertThat(verdict(out, "AETHER")).as(out.out()).isEqualTo("unread");
    }

    // ---- 10. F5: every exec / env path of a unit is checked down its whole chain ---------------------------------------------------
    private static final List<String> UNIT_PATH_LINES = List.of("ExecStart={ path=/opt/x/run ; argv[]=/opt/x/run ; ignore_errors=no ; }",
                                                                "ExecStartPre={ path=/opt/x/run ; argv[]=/opt/x/run ; ignore_errors=no ; }",
                                                                "ExecStartPost={ path=/opt/x/run ; argv[]=/opt/x/run ; ignore_errors=no ; }",
                                                                "ExecStop={ path=/opt/x/run ; argv[]=/opt/x/run ; ignore_errors=no ; }",
                                                                "ExecStopPost={ path=/opt/x/run ; argv[]=/opt/x/run ; ignore_errors=no ; }",
                                                                "ExecReload={ path=/opt/x/run ; argv[]=/opt/x/run ; ignore_errors=no ; }",
                                                                "ExecCondition={ path=/opt/x/run ; argv[]=/opt/x/run ; ignore_errors=no ; }",
                                                                "EnvironmentFiles=/opt/x/run (ignore_errors=no)",
                                                                "WorkingDirectory=/opt/x");

    private void aUnitWithExecPath(String line) throws Exception {
        box.mutate(() -> box.put("opt/x/run", "x"));
        aUnit("o.service",
              "User=root\nActiveState=active\nUnitFileState=enabled\nFragmentPath=/etc/systemd/system/o.service\n" + line);
    }

    static List<String> unitPathLines() {
        return UNIT_PATH_LINES;
    }

    @ParameterizedTest
    @MethodSource("unitPathLines")
    void anExecOrEnvPathOfAUnit_inADirectoryTheUidsCanWrite_isRed_forTheUidAndForAether(String line) throws Exception {
        aUnitWithExecPath(line);
        box.chmod("777", "opt/x");
        var out = box.compare();

        assertThat(verdict(out, "D9")).as("D9 of\n%s", out.out()).isEqualTo("red");
        assertThat(lines(out, "D9")).as(out.out()).contains("/opt/x");
        assertThat(verdict(out, "AETHER")).as("AETHER of\n%s", out.out()).isEqualTo("red");
        assertThat(lines(out, "AETHER")).as(out.out()).contains("/opt/x");
        assertThat(out.rc()).isEqualTo(82);
    }

    @ParameterizedTest
    @MethodSource("unitPathLines")
    void anExecOrEnvPathOfAUnit_inADirectoryNobodyCanWrite_isGreen(String line) throws Exception {
        aUnitWithExecPath(line);
        var out = box.compare();

        assertThat(out.rc()).as(out.out()).isZero();
    }

    // ---- 11. F6: a baseline is not taken from a uid that reaches docker or any root-equivalent group ----------------------------------
    @ParameterizedTest
    @ValueSource(strings = {"docker:998", "disk:6", "lxd:110", "sudo:27", "adm:4"})
    void take_refusesABaselineInWhichTemperIsInARootEquivalentGroup(String named) throws Exception {
        var name = named.split(":")[0];
        var gid = Integer.parseInt(named.split(":")[1]);

        group(name, gid, "tpc");
        box.answer("id.tpc", "tpc " + name + "\n");
        box.subject(DriftFixture.TPC);
        var out = box.run("take", "tpc", DriftFixture.REV);

        assertThat(out.rc()).as("rc of take, stdout:\n%s", out.out()).isEqualTo(83);
        assertThat(out.out()).as("no baseline is printed").isEmpty();
        assertThat(out.err()).contains("refused").contains(name);
    }

    @Test
    void take_refusesABaselineInWhichTemperHoldsDockerOnlyOnARunningProcess() throws Exception {
        group("docker", 998, "");
        box.mutate(() -> box.process(399,
                                     DriftFixture.TPC,
                                     "2999 998",
                                     "0000000000000000",
                                     "/user.slice/user-2999.slice/user@2999.service/app.slice/a.service",
                                     "user:[4026531837]"));
        box.subject(DriftFixture.TPC);
        var out = box.run("take", "tpc", DriftFixture.REV);

        assertThat(out.rc()).as("rc of take, stdout:\n%s", out.out()).isEqualTo(83);
        assertThat(out.out()).isEmpty();
        assertThat(out.err()).contains("refused").contains("docker");
    }

    @Test
    void take_acceptsABaselineInWhichTemperIsInAnOtherGroup() throws Exception {
        group("systemd-journal", 997, "tpc");
        box.answer("id.tpc", "tpc systemd-journal\n");
        box.subject(DriftFixture.TPC);
        var out = box.run("take", "tpc", DriftFixture.REV);

        assertThat(out.rc()).as(out.err()).isZero();
        assertThat(out.out()).contains("\"version\"");
    }
}
