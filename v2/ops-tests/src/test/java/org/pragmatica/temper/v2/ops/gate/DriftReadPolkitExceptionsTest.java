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

/// C-SWITCH-R10 (2), amendments a and b: an exception row is ONE shape, (account, kind, object, fingerprint) plus an optional attestation
/// (operator, reviewer, date), read by S3 from the root-only file /etc/temper/exceptions [guess: path]. kind polkit: (rule file path, its sha256);
/// it exempts ONLY the grants of that one file to that account. kind group: (group name, its gid); it exempts ONLY that one membership. An
/// attested polkit row may cover a file the reader cannot read whole; the census prints it apart as "operator-attested". Each row is red when
/// its fingerprint no longer matches, when the account holds any other privilege, when the account has a login shell, and the file is not
/// believed when anyone but root may write it. A further account with a grant and no row is red.
///
/// The host is bigboy's own, UNEDITED: its 16 polkit rule files, passwd and group, copied byte for byte (gate/polkit-bigboy). The admin set is
/// {siy, aether}. Six rows make it green: the five polkit rows and syslog's membership of adm (gid 4); a seventh, attested row covers
/// 20-gnome-initial-setup.rules, which the reader cannot read whole (a `var` and a string result) [guess: operator siy, reviewer cto, the date].
class DriftReadPolkitExceptionsTest {
    private static final Path BIGBOY = Path.of("src", "test", "resources", "gate", "polkit-bigboy").toAbsolutePath();
    private static final String RULES = "usr/share/polkit-1/rules.d/";
    private static final String EXCEPTIONS = "etc/temper/exceptions";
    private static final String DESKTOP = "/usr/share/polkit-1/rules.d/com.ubuntu.desktop.rules";
    private static final String DESKTOP_SHA = "67b040fac7c4bd07e050aca9d7645a5714f9170d14cbd9e8fcd79b2e825c556e";
    private static final String INITIAL_SETUP = "gnome-initial-setup polkit /usr/share/polkit-1/rules.d/20-gnome-initial-setup.rules "
                                                + "e8d930c2f4ef56727ab4e64ebe21c98e3ab7aaf3a4079d15ddc6acf324a5a412 siy cto 2026-12-10";
    private static final List<String> ROWS = List.of(
        "cups-browsed polkit " + DESKTOP + " " + DESKTOP_SHA,
        "cups-pk-helper polkit " + DESKTOP + " " + DESKTOP_SHA,
        "geoclue polkit /usr/share/polkit-1/rules.d/org.freedesktop.GeoClue2.rules 392e205d6b993b8e629c35ddd2307ad8460bd41ff893801028c2e530fe816567",
        "gnome-remote-desktop polkit /usr/share/polkit-1/rules.d/20-gnome-remote-desktop.rules 559f983aa50bbea8f4927fa96dc06a4e0f781617495339155b2bd4d077ec4607",
        "systemd-network polkit /usr/share/polkit-1/rules.d/systemd-networkd.rules f199e386a9297858331b00df07ed0b0ee5fcf4bea67f6c0bccc8a92b7e310bbd",
        "syslog group adm 4");
    private static final List<String> ALL = java.util.stream.Stream.concat(ROWS.stream(), java.util.stream.Stream.of(INITIAL_SETUP)).toList();

    private DriftFixture box;

    @BeforeEach
    void bigboy() throws Exception {
        box = DriftFixture.create();
        box.mutate(() -> {
            box.put("etc/passwd", real("passwd"));
            box.put("etc/group", real("group"));
            try (var files = Files.list(BIGBOY)) {
                for (var f : files.filter(p -> p.getFileName().toString().endsWith(".rules")).sorted().toList()) {
                    box.put(RULES + f.getFileName(), Files.readString(f));
                }
            }
            box.put("etc/temper/admins", "siy\naether\n");
        });
        box.chmod("600", "etc/temper/admins");
        exceptions(ALL);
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

    /// An exceptions edit is an act: the act's ledger line folds the new file into field 3 (C-SWITCH-R10c1), which compare mode's D9 checks.
    private void exceptions(String content, String mode) throws Exception {
        box.mutate(() -> {
            box.put(EXCEPTIONS, content);
            box.writeLedger(DriftFixture.REV);
        });
        box.chmod(mode, EXCEPTIONS);
    }

    private void edit(String rel, String from, String to) throws Exception {
        var text = Files.readString(box.root.resolve(rel));

        assertThat(text).as("the anchor in %s", rel).contains(from);
        box.mutate(() -> box.put(rel, text.replace(from, to)));
    }

    /// Green, and the census prints the attested row apart: S3 cannot verify the operator's reading of a file it cannot read whole.
    private static void green(GateScripts.Out out) {
        assertThat(out.rc()).as("<<s3 green rc>> %s%s", out.out(), out.err()).isZero();
        assertThat(out.out()).as("<<s3 green verdict>>").isEqualTo("drift-read s3: green\noperator-attested: " + INITIAL_SETUP + "\n");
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
    void bigboyAsItIs_withItsSixRowsAndTheAttestedOne_isGreen() throws Exception {
        green(box.run("s3"));
    }

    /// Each of the 6 rows is load-bearing: without it, that account's grant in that file (or its membership of adm) reaches root.
    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3, 4, 5})
    void bigboyWithOneRowRemoved_isRedNamingThatAccount(int dropped) throws Exception {
        var row = ROWS.get(dropped).split(" ");

        exceptions(ALL.stream().filter(r -> !r.equals(ROWS.get(dropped))).toList());

        var out = box.run("s3");

        red(out, row[1].equals("group") ? "principal syslog: holds group adm" : "principal " + row[0] + ": polkit rule " + row[2] + " grants it root");
        assertThat(out.out().lines().filter(l -> l.startsWith("red: ")).toList()).as("only the dropped row's grant is red:\n%s", out.out())
                                                                                .allMatch(l -> l.contains("principal " + row[0] + ":"));
    }

    @Test
    void bigboyWithNoExceptionFile_isRedOnSyslog_andUnreadOnTheInitialSetupFile() throws Exception {
        box.mutate(() -> Files.delete(box.root.resolve(EXCEPTIONS)));

        var out = box.run("s3");

        red(out, "principal syslog: holds group adm");
        assertThat(out.out()).as(out.out()).containsPattern("(?m)^unread: .*20-gnome-initial-setup\\.rules");
    }

    @Test
    void bigboyWithoutTheInitialSetupFile_andNoExceptionFile_isRedOnEveryOneOfTheSixAccounts() throws Exception {
        box.mutate(() -> {
            Files.delete(box.root.resolve(EXCEPTIONS));
            Files.delete(box.root.resolve(RULES + "20-gnome-initial-setup.rules"));
        });

        red(box.run("s3"), "principal cups-browsed:", "principal cups-pk-helper:", "principal geoclue:", "principal gnome-remote-desktop:",
            "principal systemd-network:", "principal syslog: holds group adm");
    }

    // ---- amendment b: a file the reader cannot read whole is Unread, unless an attested row pins its bytes --------------------------------

    @Test
    void theInitialSetupRuleFileWithoutItsAttestedRow_isUnread_neverGreen() throws Exception {
        exceptions(ROWS);

        unread(box.run("s3"), "20-gnome-initial-setup.rules");
    }

    @Test
    void theInitialSetupRowWithoutItsAttestation_isUnread_neverGreen() throws Exception {
        exceptions(java.util.stream.Stream.concat(ROWS.stream(), java.util.stream.Stream.of(INITIAL_SETUP.replace(" siy cto 2026-12-10", ""))).toList());

        unread(box.run("s3"), "20-gnome-initial-setup.rules");
    }

    @Test
    void theInitialSetupFileChangedAfterItsAttestedRow_isUnread_neverGreen() throws Exception {
        edit(RULES + "20-gnome-initial-setup.rules", "    return undefined;\n});", "    return undefined;\n});\n// changed");

        unread(box.run("s3"), "20-gnome-initial-setup.rules");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\nif (true) return polkit.Result.YES;\n", "\nreturn 'yes';\n", "\n// note\u2028return 'yes';\n",
                            "\npolkit.addRule(function(action, subject) { var x = 1; return 'yes'; });\n"})
    void aParsedFileWithAStatementAppended_isUnread_neverGreen(String appended) throws Exception {
        box.mutate(() -> box.put("etc/polkit-1/rules.d/60-x.rules",
                                 "polkit.addRule(function(action, subject) {\n    if (subject.user == \"geoclue\") { return polkit.Result.NO; }\n});\n" + appended));

        unread(box.run("s3"), "60-x.rules");
    }

    private static void unread(GateScripts.Out out, String token) {
        assertThat(out.rc()).as("<<s3 unread rc>> %s%s", out.out(), out.err()).isEqualTo(83);
        assertThat(out.out()).as("<<s3 unread verdict>>").startsWith("drift-read s3: unread").contains(token);
    }

    // ---- amendment a: a group row exempts only that one membership, and only at its gid --------------------------------------------------

    @Test
    void aGroupRowWhoseGidIsNotTheGroups_isRed_andTheMembershipIsNotExempt() throws Exception {
        exceptions(ALL.stream().map(r -> r.equals("syslog group adm 4") ? "syslog group adm 40" : r).toList());

        red(box.run("s3"), "exception syslog group adm 40: the group's gid is not the row's", "principal syslog: holds group adm");
    }

    @Test
    void aGroupRowExemptsNoOtherMembership() throws Exception {
        edit("etc/group", "docker:x:984:siy,aether\n", "docker:x:984:siy,aether,syslog\n");

        red(box.run("s3"), "exception account syslog holds another privilege: holds group docker");
    }

    @Test
    void aGroupRowExemptsNoOtherMemberOfTheGroup() throws Exception {
        edit("etc/group", "adm:x:4:syslog,siy\n", "adm:x:4:syslog,siy,saned\n");

        red(box.run("s3"), "principal saned: holds group adm");
    }

    @Test
    void aGroupRowsAccountWithALoginShell_isRed() throws Exception {
        edit("etc/passwd", "syslog:x:102:102::/nonexistent:/usr/sbin/nologin\n", "syslog:x:102:102::/nonexistent:/bin/bash\n");

        red(box.run("s3"), "exception account syslog has a login shell (/bin/bash)");
    }

    // ---- RED: the file's hash no longer matches the row ------------------------------------------------------------------------------------

    @Test
    void aRuleFileChangedAfterItsRowWasWritten_isRedNamingTheRow_andItsGrantsAreNotExempt() throws Exception {
        edit(RULES + "org.freedesktop.GeoClue2.rules", "});\n", "});\n// changed\n");

        red(box.run("s3"), "exception geoclue polkit /usr/share/polkit-1/rules.d/org.freedesktop.GeoClue2.rules 392e205d6b993b8e629c35ddd2307ad8460bd41ff893801028c2e530fe816567: the file's sha256 is",
            "principal geoclue: polkit rule /usr/share/polkit-1/rules.d/org.freedesktop.GeoClue2.rules grants it root");
    }

    @Test
    void aRowWhoseFileIsGone_isRed() throws Exception {
        box.mutate(() -> Files.delete(box.root.resolve(RULES + "systemd-networkd.rules")));

        red(box.run("s3"), "exception systemd-network polkit /usr/share/polkit-1/rules.d/systemd-networkd.rules f199e386a9297858331b00df07ed0b0ee5fcf4bea67f6c0bccc8a92b7e310bbd: the file's sha256 is");
    }

    // ---- RED: the exempted account holds any other privilege ------------------------------------------------------------------------------

    /// A sudo rule of any runas is a privilege the row does not cover, even one the closure does not count (nobody reaches no power).
    @Test
    void anExemptedAccountWithASudoRuleOfAnyRunas_isRed() throws Exception {
        box.answer("sudoU.geoclue", "User geoclue may run the following commands on h:\n    (nobody) NOPASSWD: /usr/bin/true\n");

        red(box.run("s3"), "exception account geoclue holds another privilege: sudo runas (nobody)");
    }

    @Test
    void anExemptedAccountThatHoldsARootEquivalentGroup_isRed() throws Exception {
        edit("etc/group", "docker:x:984:siy,aether\n", "docker:x:984:siy,aether,geoclue\n");

        red(box.run("s3"), "exception account geoclue holds another privilege: holds group docker");
    }

    @Test
    void anExemptedAccountWithAGrantInAnotherFile_isRed() throws Exception {
        box.mutate(() -> box.put("etc/polkit-1/rules.d/60-geo.rules",
                                 "polkit.addRule(function(action, subject) {\n    if (subject.user == \"geoclue\") { return polkit.Result.YES; }\n});\n"));

        red(box.run("s3"), "exception account geoclue holds another privilege: polkit rule /etc/polkit-1/rules.d/60-geo.rules");
    }

    @Test
    void anExemptedAccountWithUidZero_isRed() throws Exception {
        edit("etc/passwd", "geoclue:x:114:117:", "geoclue:x:0:117:");

        red(box.run("s3"), "exception account geoclue holds another privilege: uid 0, the uid of root");
    }

    @Test
    void anExemptedAccountWithTempersUid_isRed() throws Exception {
        box.mutate(() -> {
            box.put("etc/passwd", Files.readString(box.root.resolve("etc/passwd")).replace("geoclue:x:114:117:", "geoclue:x:2001:117:")
                                  + "temper:x:2001:2001::/home/temper:/bin/sh\n");
            box.put("etc/group", Files.readString(box.root.resolve("etc/group")) + "temper:x:2001:\n");
        });

        red(box.run("s3"), "exception account geoclue holds another privilege: uid 2001, the uid of temper");
    }

    // ---- RED: the account has a login shell -----------------------------------------------------------------------------------------------

    /// "No login" is a passwd shell field naming a program that refuses every session: /usr/sbin/nologin, /bin/false, /usr/bin/false.
    /// Every other value is a login shell: an empty field is /bin/sh to login(1) and sshd, and any other path runs as the account's session.
    @ParameterizedTest
    @ValueSource(strings = {"/bin/bash", "/bin/sh", "", "/bin/sync", "/usr/sbin/nologin2"})
    void anExemptedAccountWithALoginShell_isRed(String shell) throws Exception {
        edit("etc/passwd", "geoclue:x:114:117::/var/lib/geoclue:/usr/sbin/nologin\n", "geoclue:x:114:117::/var/lib/geoclue:" + shell + "\n");

        red(box.run("s3"), "exception account geoclue has a login shell (" + shell + ")");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/bin/false", "/usr/bin/false"})
    void anExemptedAccountWhoseShellIsFalse_hasNoLogin(String shell) throws Exception {
        edit("etc/passwd", "geoclue:x:114:117::/var/lib/geoclue:/usr/sbin/nologin\n", "geoclue:x:114:117::/var/lib/geoclue:" + shell + "\n");

        green(box.run("s3"));
    }

    @Test
    void aRowForAnAccountThatDoesNotExist_isRed() throws Exception {
        exceptions(String.join("\n", ALL) + "\nghost polkit " + DESKTOP + " " + DESKTOP_SHA + "\n", "600");

        red(box.run("s3"), "exception account ghost is not in /etc/passwd");
    }

    // ---- RED: a sixth account with a grant and no row ---------------------------------------------------------------------------------------

    /// The desktop file's rows exempt cups-browsed and cups-pk-helper only: a third member of lpadmin is red, though the file's hash matches.
    @Test
    void aSixthAccountGrantedByAnExemptedFile_isRed() throws Exception {
        edit("etc/group", "lpadmin:x:114:siy\n", "lpadmin:x:114:siy,saned\n");

        red(box.run("s3"), "principal saned: polkit rule " + DESKTOP + " grants it root (group lpadmin)");
    }

    // ---- v303 B1: a row exempts only the account itself; whoever acts AS it still reaches root (its edge stays in the closure) -----------

    /// saned may run commands as geoclue, whose GeoClue2 grant a row exempts: saned reaches root through geoclue.
    @Test
    void aSudoRunasToAPolkitRowsAccount_isRed() throws Exception {
        box.answer("sudoU.saned", "User saned may run the following commands on h:\n    (geoclue) NOPASSWD: ALL\n");

        red(box.run("s3"), "principal saned: sudo runas (geoclue)", "saned -> geoclue -> root");
    }

    /// saned may run commands as syslog, whose membership of adm a group row exempts: saned reaches adm through syslog.
    @Test
    void aSudoRunasToAGroupRowsAccount_isRed() throws Exception {
        box.answer("sudoU.saned", "User saned may run the following commands on h:\n    (syslog) NOPASSWD: ALL\n");

        red(box.run("s3"), "principal saned: sudo runas (syslog)", "saned -> syslog -> group adm");
    }

    /// The attested row's account is the operator's reading of the file: it stands in the closure like a parsed grant, so acting as it is red.
    @Test
    void aSudoRunasToTheAttestedRowsAccount_isRed() throws Exception {
        box.answer("sudoU.saned", "User saned may run the following commands on h:\n    (gnome-initial-setup) NOPASSWD: ALL\n");

        red(box.run("s3"), "principal saned: sudo runas (gnome-initial-setup)", "saned -> gnome-initial-setup -> root");
    }

    // ---- v303 B2: bytes that are not strict UTF-8 are Unread (duktape takes an overlong C0 8A as a line end: the comment ends, the YES runs) ---

    @ParameterizedTest
    @ValueSource(strings = {"// note \u00c0\u008a return polkit.Result.YES;\n", "if (subject.user == \"geo\u00c0\u008aclue\") { return polkit.Result.YES; }\n"})
    void aRuleFileWithAnOverlongLineEnd_isUnread_neverGreen(String latin1) throws Exception {
        var head = "polkit.addRule(function(action, subject) {\n    if (subject.user == \"geoclue\") { return polkit.Result.NO; }\n";
        var bytes = (head + latin1 + "});\n").getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);

        box.mutate(() -> {
            var file = box.root.resolve("etc/polkit-1/rules.d/60-x.rules");

            Files.createDirectories(file.getParent());
            Files.write(file, bytes);
        });

        unread(box.run("s3"), "60-x.rules");
    }

    // ---- RED: the exception file is writable by someone other than root -------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"620", "602", "666"})
    void anExceptionFileOthersMayWrite_isRedAndNotBelieved(String mode) throws Exception {
        withoutTheInitialSetupFile();  // a list not believed attests nothing: with the file, the polkit read is unread and draws no grant to name
        exceptions(String.join("\n", ROWS) + "\n", mode);

        red(box.run("s3"), "/etc/temper/exceptions is not root-only", "principal geoclue: polkit rule");
    }

    @Test
    void anExceptionFileInADirectoryOthersMayWrite_isRedAndNotBelieved() throws Exception {
        withoutTheInitialSetupFile();
        exceptions(ROWS);
        box.chmod("775", "etc/temper");

        red(box.run("s3"), "/etc/temper/exceptions is not root-only (directory /etc/temper", "principal geoclue: polkit rule");
    }

    private void withoutTheInitialSetupFile() throws Exception {
        box.mutate(() -> Files.delete(box.root.resolve(RULES + "20-gnome-initial-setup.rules")));
    }

    @Test
    void anExceptionFileThatIsALink_isUnread_neverBelieved() throws Exception {
        box.mutate(() -> {
            Files.move(box.root.resolve(EXCEPTIONS), box.root.resolve("etc/temper/real-exceptions"));
            Files.createSymbolicLink(box.root.resolve(EXCEPTIONS), Path.of("real-exceptions"));
        });

        var out = box.run("s3");

        assertThat(out.rc()).as("<<s3 link rc>> %s%s", out.out(), out.err()).isNotZero();
        assertThat(out.out()).contains("cannot read /etc/temper/exceptions").doesNotStartWith("drift-read s3: green");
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
        exceptions(List.of("geo polkit /" + RULES + "geo.rules " + sha));

        var withRow = box.compare();

        exceptions("", "600");

        var withoutRow = box.compare();

        assertThat(withRow.out()).as(withRow.out()).contains("AETHER green");
        assertThat(withoutRow.out()).as(withoutRow.out()).contains("AETHER red").contains("principal geo: polkit rule /" + RULES + "geo.rules grants it root");
    }
}
