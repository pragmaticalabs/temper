package org.pragmatica.temper.v2.ops.gate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/// C-SWITCH-R10 (2): a polkit exception row is (account, rule file path, sha256 of that file), read by S3 from the root-only file
/// /etc/temper/polkit-exceptions [guess: path]. A row exempts ONLY the grants of that one file to that account; it is red when the file's
/// hash no longer matches, when the account holds any other privilege, when the account has a login shell, and the file is not believed
/// when anyone but root may write it. A sixth account with a grant and no row is red.
///
/// The host is bigboy's own: its 16 polkit rule files, passwd and group, copied byte for byte (gate/polkit-bigboy). The admin set is
/// {siy, aether} (siy as SUDO_USER, aether the owner's login). ONE edit to the real group file: syslog is dropped from adm (adm is a
/// root-equivalent group of the table, a finding of its own that this ruling does not cover: [bigboyGroupAsIs_isRedOnlyOnSyslogInAdm]).
/// 20-gnome-initial-setup.rules is left out of the green host: the reader cannot follow it (a string result under a variable condition),
/// so a host carrying it is unread ([theInitialSetupRuleFile_isUnread_neverGreen]).
class DriftReadPolkitExceptionsTest {
    private static final Path BIGBOY = Path.of("src", "test", "resources", "gate", "polkit-bigboy").toAbsolutePath();
    private static final String RULES = "usr/share/polkit-1/rules.d/";
    private static final String EXCEPTIONS = "etc/temper/polkit-exceptions";
    private static final String DESKTOP = "/usr/share/polkit-1/rules.d/com.ubuntu.desktop.rules";
    private static final List<String> ROWS = List.of(
        "cups-browsed " + DESKTOP + " 67b040fac7c4bd07e050aca9d7645a5714f9170d14cbd9e8fcd79b2e825c556e",
        "cups-pk-helper " + DESKTOP + " 67b040fac7c4bd07e050aca9d7645a5714f9170d14cbd9e8fcd79b2e825c556e",
        "geoclue /usr/share/polkit-1/rules.d/org.freedesktop.GeoClue2.rules 392e205d6b993b8e629c35ddd2307ad8460bd41ff893801028c2e530fe816567",
        "gnome-remote-desktop /usr/share/polkit-1/rules.d/20-gnome-remote-desktop.rules 559f983aa50bbea8f4927fa96dc06a4e0f781617495339155b2bd4d077ec4607",
        "systemd-network /usr/share/polkit-1/rules.d/systemd-networkd.rules f199e386a9297858331b00df07ed0b0ee5fcf4bea67f6c0bccc8a92b7e310bbd");

    private DriftFixture box;

    @BeforeEach
    void bigboy() throws Exception {
        box = DriftFixture.create();
        box.mutate(() -> {
            box.put("etc/passwd", real("passwd"));
            box.put("etc/group", real("group").replace("adm:x:4:syslog,siy\n", "adm:x:4:siy\n"));
            try (var files = Files.list(BIGBOY)) {
                for (var f : files.filter(p -> p.getFileName().toString().endsWith(".rules")).sorted().toList()) {
                    if (!f.getFileName().toString().equals("20-gnome-initial-setup.rules")) {
                        box.put(RULES + f.getFileName(), Files.readString(f));
                    }
                }
            }
            box.put("etc/temper/admins", "siy\naether\n");
        });
        box.chmod("600", "etc/temper/admins");
        exceptions(ROWS);
    }

    @AfterEach
    void removeTheHost() throws Exception {
        box.close();
    }

    private static String real(String name) throws Exception {
        return Files.readString(BIGBOY.resolve(name));
    }

    private void exceptions(List<String> rows) throws Exception {
        exceptions(rows.stream().map(r -> r + "\n").collect(Collectors.joining()), "600");
    }

    private void exceptions(String content, String mode) throws Exception {
        box.mutate(() -> box.put(EXCEPTIONS, content));
        box.chmod(mode, EXCEPTIONS);
    }

    private void edit(String rel, String from, String to) throws Exception {
        var text = Files.readString(box.root.resolve(rel));

        assertThat(text).as("the anchor in %s", rel).contains(from);
        box.mutate(() -> box.put(rel, text.replace(from, to)));
    }

    private static void green(GateScripts.Out out) {
        assertThat(out.rc()).as("<<s3 green rc>> %s%s", out.out(), out.err()).isZero();
        assertThat(out.out()).as("<<s3 green verdict>>").isEqualTo("drift-read s3: green\n");
    }

    private static void red(GateScripts.Out out, String... tokens) {
        assertThat(out.rc()).as("<<s3 red rc>> %s%s", out.out(), out.err()).isEqualTo(82);
        assertThat(out.out()).as("<<s3 red verdict>>").startsWith("drift-read s3: red");
        for (var token : tokens) {
            assertThat(out.out()).as("<<s3 red names>> %s", token).contains(token);
        }
    }

    // ---- the bigboy host, end to end -----------------------------------------------------------------------------------------------------

    @Test
    void bigboyWithItsFiveRows_isGreen() throws Exception {
        green(box.run("s3"));
    }

    /// Each of the 5 rows is load-bearing: without it, that account's grant in that file reaches root.
    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3, 4})
    void bigboyWithOneRowRemoved_isRedNamingThatAccountAndFile(int dropped) throws Exception {
        var row = ROWS.get(dropped).split(" ");

        exceptions(ROWS.stream().filter(r -> !r.equals(ROWS.get(dropped))).toList());

        var out = box.run("s3");

        red(out, "principal " + row[0] + ": polkit rule " + row[1] + " grants it root");
        assertThat(out.out().lines().filter(l -> l.startsWith("red: ")).toList()).as("only the dropped row's grant is red:\n%s", out.out())
                                                                                .allMatch(l -> l.contains("principal " + row[0] + ":"));
    }

    @Test
    void bigboyWithNoExceptionFile_isRedOnEveryOneOfTheFiveAccounts() throws Exception {
        box.mutate(() -> Files.delete(box.root.resolve(EXCEPTIONS)));

        red(box.run("s3"), "principal cups-browsed:", "principal cups-pk-helper:", "principal geoclue:", "principal gnome-remote-desktop:",
            "principal systemd-network:");
    }

    @Test
    void bigboyGroupAsIs_isRedOnlyOnSyslogInAdm() throws Exception {
        box.mutate(() -> box.put("etc/group", real("group")));

        var out = box.run("s3");

        red(out, "principal syslog: holds group adm");
        assertThat(out.out().lines().filter(l -> l.startsWith("red: ")).toList()).as(out.out()).allMatch(l -> l.contains("principal syslog:"));
    }

    @Test
    void theInitialSetupRuleFile_isUnread_neverGreen() throws Exception {
        box.mutate(() -> box.put(RULES + "20-gnome-initial-setup.rules", real("20-gnome-initial-setup.rules")));

        var out = box.run("s3");

        assertThat(out.rc()).as("<<s3 initial setup rc>> %s%s", out.out(), out.err()).isEqualTo(83);
        assertThat(out.out()).startsWith("drift-read s3: unread").contains("20-gnome-initial-setup.rules");
    }

    // ---- RED: the file's hash no longer matches the row ------------------------------------------------------------------------------------

    @Test
    void aRuleFileChangedAfterItsRowWasWritten_isRedNamingTheRow_andItsGrantsAreNotExempt() throws Exception {
        edit(RULES + "org.freedesktop.GeoClue2.rules", "});\n", "});\n// changed\n");

        red(box.run("s3"), "polkit exception geoclue /usr/share/polkit-1/rules.d/org.freedesktop.GeoClue2.rules: the file's sha256 is",
            "principal geoclue: polkit rule /usr/share/polkit-1/rules.d/org.freedesktop.GeoClue2.rules grants it root");
    }

    @Test
    void aRowWhoseFileIsGone_isRed() throws Exception {
        box.mutate(() -> Files.delete(box.root.resolve(RULES + "systemd-networkd.rules")));

        red(box.run("s3"), "polkit exception systemd-network /usr/share/polkit-1/rules.d/systemd-networkd.rules: the file's sha256 is");
    }

    // ---- RED: the exempted account holds any other privilege ------------------------------------------------------------------------------

    /// A sudo rule of any runas is a privilege the row does not cover, even one the closure does not count (nobody reaches no power).
    @Test
    void anExemptedAccountWithASudoRuleOfAnyRunas_isRed() throws Exception {
        box.answer("sudoU.geoclue", "User geoclue may run the following commands on h:\n    (nobody) NOPASSWD: /usr/bin/true\n");

        red(box.run("s3"), "polkit exception account geoclue holds another privilege: sudo runas (nobody)");
    }

    @Test
    void anExemptedAccountThatHoldsARootEquivalentGroup_isRed() throws Exception {
        edit("etc/group", "docker:x:984:siy,aether\n", "docker:x:984:siy,aether,geoclue\n");

        red(box.run("s3"), "polkit exception account geoclue holds another privilege: holds group docker");
    }

    @Test
    void anExemptedAccountWithAGrantInAnotherFile_isRed() throws Exception {
        box.mutate(() -> box.put("etc/polkit-1/rules.d/60-geo.rules",
                                 "polkit.addRule(function(action, subject) {\n    if (subject.user == \"geoclue\") { return polkit.Result.YES; }\n});\n"));

        red(box.run("s3"), "polkit exception account geoclue holds another privilege: polkit rule /etc/polkit-1/rules.d/60-geo.rules");
    }

    @Test
    void anExemptedAccountWithUidZero_isRed() throws Exception {
        edit("etc/passwd", "geoclue:x:114:117:", "geoclue:x:0:117:");

        red(box.run("s3"), "polkit exception account geoclue holds another privilege: uid 0, the uid of root");
    }

    @Test
    void anExemptedAccountWithTempersUid_isRed() throws Exception {
        box.mutate(() -> {
            box.put("etc/passwd", Files.readString(box.root.resolve("etc/passwd")).replace("geoclue:x:114:117:", "geoclue:x:2001:117:")
                                  + "temper:x:2001:2001::/home/temper:/bin/sh\n");
            box.put("etc/group", Files.readString(box.root.resolve("etc/group")) + "temper:x:2001:\n");
        });

        red(box.run("s3"), "polkit exception account geoclue holds another privilege: uid 2001, the uid of temper");
    }

    // ---- RED: the account has a login shell -----------------------------------------------------------------------------------------------

    /// "No login" is a passwd shell field naming a program that refuses every session: /usr/sbin/nologin, /bin/false, /usr/bin/false.
    /// Every other value is a login shell: an empty field is /bin/sh to login(1) and sshd, and any other path runs as the account's session.
    @ParameterizedTest
    @ValueSource(strings = {"/bin/bash", "/bin/sh", "", "/bin/sync", "/usr/sbin/nologin2"})
    void anExemptedAccountWithALoginShell_isRed(String shell) throws Exception {
        edit("etc/passwd", "geoclue:x:114:117::/var/lib/geoclue:/usr/sbin/nologin\n", "geoclue:x:114:117::/var/lib/geoclue:" + shell + "\n");

        red(box.run("s3"), "polkit exception account geoclue has a login shell (" + shell + ")");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/bin/false", "/usr/bin/false"})
    void anExemptedAccountWhoseShellIsFalse_hasNoLogin(String shell) throws Exception {
        edit("etc/passwd", "geoclue:x:114:117::/var/lib/geoclue:/usr/sbin/nologin\n", "geoclue:x:114:117::/var/lib/geoclue:" + shell + "\n");

        green(box.run("s3"));
    }

    @Test
    void aRowForAnAccountThatDoesNotExist_isRed() throws Exception {
        exceptions(String.join("\n", ROWS) + "\nghost " + DESKTOP + " 67b040fac7c4bd07e050aca9d7645a5714f9170d14cbd9e8fcd79b2e825c556e\n", "600");

        red(box.run("s3"), "polkit exception account ghost is not in /etc/passwd");
    }

    // ---- RED: a sixth account with a grant and no row ---------------------------------------------------------------------------------------

    /// The desktop file's rows exempt cups-browsed and cups-pk-helper only: a third member of lpadmin is red, though the file's hash matches.
    @Test
    void aSixthAccountGrantedByAnExemptedFile_isRed() throws Exception {
        edit("etc/group", "lpadmin:x:114:siy\n", "lpadmin:x:114:siy,saned\n");

        red(box.run("s3"), "principal saned: polkit rule " + DESKTOP + " grants it root (group lpadmin)");
    }

    // ---- RED: the exception file is writable by someone other than root -------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"620", "602", "666"})
    void anExceptionFileOthersMayWrite_isRedAndNotBelieved(String mode) throws Exception {
        exceptions(String.join("\n", ROWS) + "\n", mode);

        red(box.run("s3"), "/etc/temper/polkit-exceptions is not root-only", "principal geoclue: polkit rule");
    }

    @Test
    void anExceptionFileInADirectoryOthersMayWrite_isRedAndNotBelieved() throws Exception {
        box.chmod("775", "etc/temper");

        red(box.run("s3"), "/etc/temper/polkit-exceptions is not root-only (directory /etc/temper", "principal geoclue: polkit rule");
    }

    @Test
    void anExceptionFileThatIsALink_isUnread_neverBelieved() throws Exception {
        box.mutate(() -> {
            Files.move(box.root.resolve(EXCEPTIONS), box.root.resolve("etc/temper/real-exceptions"));
            Files.createSymbolicLink(box.root.resolve(EXCEPTIONS), Path.of("real-exceptions"));
        });

        var out = box.run("s3");

        assertThat(out.rc()).as("<<s3 link rc>> %s%s", out.out(), out.err()).isNotZero();
        assertThat(out.out()).contains("cannot read /etc/temper/polkit-exceptions").doesNotStartWith("drift-read s3: green");
    }

    // ---- the agent's periodic read (compare mode) judges the same rows --------------------------------------------------------------------

    /// The default box (the compare needs its temper and scratch accounts), with one nologin account granted by one rule file.
    @Test
    void theComparesAetherClass_readsTheSameRows() throws Exception {
        box.close();
        box = DriftFixture.create();

        var rule = "polkit.addRule(function(action, subject) {\n    if (subject.user == \"geo\") { return polkit.Result.YES; }\n});\n";
        var sha = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(rule.getBytes()));

        box.mutate(() -> {
            box.put("etc/passwd", Files.readString(box.root.resolve("etc/passwd")) + "geo:x:3005:3005::/nonexistent:/usr/sbin/nologin\n");
            box.put("etc/group", Files.readString(box.root.resolve("etc/group")) + "geo:x:3005:\n");
            box.put(RULES + "geo.rules", rule);
            box.put("etc/temper/admins", "aether\n");
        });
        box.takeBaseline();
        exceptions(List.of("geo /" + RULES + "geo.rules " + sha));

        var withRow = box.compare();

        exceptions("", "600");

        var withoutRow = box.compare();

        assertThat(withRow.out()).as(withRow.out()).contains("AETHER green");
        assertThat(withoutRow.out()).as(withoutRow.out()).contains("AETHER red").contains("principal geo: polkit rule /" + RULES + "geo.rules grants it root");
    }
}
