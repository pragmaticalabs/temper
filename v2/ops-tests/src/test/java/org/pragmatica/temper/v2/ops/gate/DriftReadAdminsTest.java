package org.pragmatica.temper.v2.ops.gate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;


/// C-BB-AETHER-HUMAN (owner, 2026-12-04; round2-inputs.md:1338-1352), which supersedes the aether lock of C-BB-PLAN 5.1. The allowed set
/// of the reach closure is {root, temper} plus the accounts named in the root-only list /etc/temper/admins; aether is no lock target:
/// on bigboy it is on the list (the owner's own login), on a cloud host the list is empty and aether, if present, is just another
/// account. Arms: (a) a listed aether draws no finding and no unread; (b) an account that is not listed and reaches root, temper or a
/// root-equivalent group is red; (c) a list that is not root-only is red and is not believed; (d) an empty or absent list leaves aether
/// with no lock rule. Each arm plants ONE thing and the AETHER class alone reads it.
class DriftReadAdminsTest {
    private static final String ADMINS = "etc/temper/admins";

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

    /// AETHER green with nothing printed under it: no red, no unread, no note.
    private static void aetherGreen(GateScripts.Out out) {
        assertThat(verdict(out, "AETHER")).as(out.out()).isEqualTo("green");
        assertThat(lines(out, "AETHER")).as(out.out()).isEmpty();
    }

    private static void aetherRed(GateScripts.Out out, String... tokens) {
        assertThat(verdict(out, "AETHER")).as(out.out()).isEqualTo("red");
        for (var token : tokens) {
            assertThat(lines(out, "AETHER")).as("the red lines of AETHER name %s:\n%s", token, out.out()).contains(token);
        }
    }

    /// The list, written by the owner (the test user plays root), then made `mode`.
    private void admins(String content, String mode) throws Exception {
        box.mutate(() -> box.put(ADMINS, content));
        box.chmod(mode, ADMINS);
    }

    private void admins(String content) throws Exception {
        admins(content, "644");
    }

    private void user(String name, int uid, String groupNames, String groupIds) throws Exception {
        box.mutate(() -> {
            box.put("etc/passwd", Files.readString(box.root.resolve("etc/passwd")) + "%1$s:x:%2$d:%2$d::/home/%1$s:/bin/sh\n".formatted(name, uid));
            box.put("etc/group", Files.readString(box.root.resolve("etc/group")) + "%s:x:%d:\n".formatted(name, uid));
            box.put("etc/shadow", Files.readString(box.root.resolve("etc/shadow")) + "%s:!:19000:0:99999:7:::\n".formatted(name));
        });
        box.answer("id." + name, groupNames + "\n");
        box.answer("idn." + name, groupIds + "\n");
    }

    private void groupWithMembers(String name, int gid, String members) throws Exception {
        box.mutate(() -> {
            var kept = Files.readString(box.root.resolve("etc/group"))
                            .lines()
                            .filter(l -> !l.startsWith(name + ":"))
                            .toList();

            box.put("etc/group", String.join("\n", kept) + "\n%s:x:%d:%s\n".formatted(name, gid, members));
        });
    }

    private void sudo(String user, String rule) throws Exception {
        box.answer("sudoU." + user, "User %s may run the following commands on h:\n    %s\n".formatted(user, rule));
    }

    /// aether as the owner's login on bigboy: a login shell, linger on, an unlocked password, docker, and root through sudo.
    private void aetherAsTheOwnersLogin() throws Exception {
        box.mutate(() -> {
            box.put("etc/passwd",
                    Files.readString(box.root.resolve("etc/passwd")).replace("/home/aether:/usr/sbin/nologin", "/home/aether:/bin/bash"));
            box.put("etc/shadow", Files.readString(box.root.resolve("etc/shadow")).replace("aether:!:", "aether:$6$salt$hash:"));
            box.put("var/lib/systemd/linger/aether", "");
        });
        box.answer("idn.aether", "2002 998\n");
        sudo("aether", "(ALL) NOPASSWD: ALL");
    }

    // ---- (a) bigboy: aether is on the list -> no lock row, no finding, no unread ---------------------------------
    @Test
    void admin_aetherAsTheOwnersLogin_isGreen_withNothingPrinted() throws Exception {
        admins("aether\n");
        aetherAsTheOwnersLogin();

        aetherGreen(box.compare());
    }

    @Test
    void admin_aetherIsNeverAsked_aFailingIdOrSudoDrawsNoUnread() throws Exception {
        admins("aether\n");
        box.answer("idn.aether", "none\n");
        box.tool("sudo", "if [ \"$3\" = aether ]; then echo boom >&2; exit 1; fi; echo \"User $3 is not allowed to run sudo on h.\"");

        aetherGreen(box.compare());
    }

    @Test
    void admin_aUnitThatRunsAsAetherAndIsLive_drawsNoFinding() throws Exception {
        admins("aether\n");
        box.answer("units", box.log("units") + "k.service loaded active running x\n");
        box.answer("show", box.log("show") + "Id=k.service\nUser=aether\nActiveState=active\nUnitFileState=enabled\nFragmentPath=/etc/systemd/system/k.service\n\n");

        aetherGreen(box.compare());
    }

    @Test
    void admin_aListFormOfComments_blankLines_andPadding_namesTheAccount() throws Exception {
        admins("# the owner's own login\n\n  aether  \n");
        aetherAsTheOwnersLogin();

        aetherGreen(box.compare());
    }

    @Test
    void admin_anotherAccountOnTheList_isAllowedToHoldDockerAndReachRoot() throws Exception {
        user("siy", 3001, "siy docker", "3001 998");
        groupWithMembers("docker", 998, "siy");
        sudo("siy", "(ALL) NOPASSWD: ALL");
        admins("aether\nsiy\n");

        aetherGreen(box.compare());
    }

    @Test
    void admin_anotherNameOfAethersUid_onTheList_isAether() throws Exception {
        box.mutate(() -> box.put("etc/passwd", Files.readString(box.root.resolve("etc/passwd")) + "owner:x:2002:2002::/home/owner:/bin/sh\n"));
        box.answer("idn.aether", "2002 998\n");
        admins("owner\n");

        aetherGreen(box.compare());
    }

    @Test
    void admin_aetherIsNotAChainOfUnitPaths_aFailingSystemctlDrawsNoUnread() throws Exception {
        admins("aether\n");
        box.tool("systemctl", "exit 1");
        var out = box.compare();

        assertThat(verdict(out, "D9")).as(out.out()).isEqualTo("unread");
        aetherGreen(out);
    }

    @Test
    void notListed_aetherWithAFailingSystemctl_isUnread() throws Exception {
        box.tool("systemctl", "exit 1");
        var out = box.compare();

        assertThat(verdict(out, "AETHER")).as(out.out()).isEqualTo("unread");
    }

    // ---- (b) an account that is NOT on the list and reaches power is red --------------------------------------
    @Test
    void notListed_anAccountHoldingDocker_isRed_theListedOneIsNot() throws Exception {
        user("bob", 3002, "bob docker", "3002 998");
        groupWithMembers("docker", 998, "bob");
        admins("aether\n");

        aetherRed(box.compare(), "principal bob: holds group docker", "(path: bob -> group docker)");
    }

    @Test
    void notListed_anAccountWithSudoToAnyone_isRed_andNamesIt() throws Exception {
        user("bob", 3002, "bob", "3002");
        sudo("bob", "(ALL) NOPASSWD: ALL");
        admins("aether\n");

        aetherRed(box.compare(), "principal bob: sudo runas (ALL)");
    }

    @Test
    void notListed_anAccountThatMayRunAsAListedAdmin_isRed() throws Exception {
        user("bob", 3002, "bob", "3002");
        sudo("bob", "(aether) /bin/true");
        admins("aether\n");

        aetherRed(box.compare(), "principal bob: sudo runas (aether)");
    }

    @Test
    void notListed_aListedNameThatIsNotTheAccount_whitelistsNothing() throws Exception {
        user("bob", 3002, "bob docker", "3002 998");
        groupWithMembers("docker", 998, "bob");
        admins("aether\nbobby\n");

        aetherRed(box.compare(), "principal bob: holds group docker");
    }

    @Test
    void notListed_aCommentedNameIsNotListed() throws Exception {
        user("bob", 3002, "bob docker", "3002 998");
        groupWithMembers("docker", 998, "bob");
        admins("aether\n# bob\n");

        aetherRed(box.compare(), "principal bob: holds group docker");
    }

    @Test
    void notListed_aetherOnACloudHostHoldingDocker_isRedLikeAnyOtherAccount() throws Exception {
        box.answer("idn.aether", "2002 998\n");
        admins("");

        aetherRed(box.compare(), "holds group docker (gid 998)", "(path: aether -> group docker)");
    }

    @Test
    void notListed_anAbsentListIsAnEmptyOne_aetherHoldingDockerIsRed() throws Exception {
        box.answer("idn.aether", "2002 998\n");

        aetherRed(box.compare(), "holds group docker (gid 998)");
    }

    // ---- (b) on a host with no aether account at all (a cloud host): the closure still runs ------------------------
    /// aether is in no source: the account lines of passwd, shadow and group are gone.
    private void noAether() throws Exception {
        box.mutate(() -> {
            box.put("etc/passwd", Files.readString(box.root.resolve("etc/passwd")).lines().filter(l -> !l.startsWith("aether:")).collect(Collectors.joining("\n", "", "\n")));
            box.put("etc/shadow", Files.readString(box.root.resolve("etc/shadow")).lines().filter(l -> !l.startsWith("aether:")).collect(Collectors.joining("\n", "", "\n")));
            box.put("etc/group", Files.readString(box.root.resolve("etc/group")).lines().filter(l -> !l.startsWith("aether:")).collect(Collectors.joining("\n", "", "\n")));
        });
    }

    @Test
    void noAether_anUnlistedAccountHoldingDocker_isRed() throws Exception {
        noAether();
        user("bob", 3002, "bob docker", "3002 998");
        groupWithMembers("docker", 998, "bob");

        aetherRed(box.compare(), "principal bob: holds group docker", "(path: bob -> group docker)");
    }

    @Test
    void noAether_anUnlistedAccountWithSudoToAnyone_isRed() throws Exception {
        noAether();
        user("bob", 3002, "bob", "3002");
        sudo("bob", "(ALL) NOPASSWD: ALL");

        aetherRed(box.compare(), "principal bob: sudo runas (ALL)");
    }

    @Test
    void noAether_theSameAccountOnTheList_isGreen_andNoAccountMeansNothingElseIsRead() throws Exception {
        noAether();
        user("bob", 3002, "bob docker", "3002 998");
        groupWithMembers("docker", 998, "bob");
        sudo("bob", "(ALL) NOPASSWD: ALL");
        admins("bob\n");

        aetherGreen(box.compare());
    }

    @Test
    void noAether_aCloudHostWithNobodyButRootTemperAndTheScratchUid_isGreen() throws Exception {
        noAether();
        admins("");

        aetherGreen(box.compare());
    }

    @Test
    void noAether_aListThatIsNotRootOnly_isRed() throws Exception {
        noAether();
        admins("bob\n", "666");

        aetherRed(box.compare(), "/etc/temper/admins is not root-only");
    }

    // ---- (c) the list is not root-only: red, and not believed ---------------------------------------------------
    @ParameterizedTest
    @ValueSource(strings = {"777", "666", "664", "646", "620", "602"})
    void notRootOnly_aListThatGroupOrOtherCanWrite_isRed(String mode) throws Exception {
        admins("aether\n", mode);

        aetherRed(box.compare(), "/etc/temper/admins is not root-only");
    }

    /// The list is trusted only if every directory of its path is root's and nobody else writes it: whoever writes /etc/temper replaces the list.
    @ParameterizedTest
    @CsvSource({"etc/temper,777", "etc/temper,775", "etc/temper,757", "etc/temper,770", "etc/temper,707", "etc,777", "etc,775", "etc,757"})
    void notRootOnly_aDirectoryOnThePathThatGroupOrOtherCanWrite_isRed(String directory, String mode) throws Exception {
        admins("aether\n", "644");
        box.chmod(mode, directory);

        aetherRed(box.compare(), "/etc/temper/admins is not root-only", "directory /" + directory);
    }

    @Test
    void notRootOnly_theNamesOfAListInAWritableDirectory_areNotBelieved() throws Exception {
        aetherAsTheOwnersLogin();
        admins("aether\n", "644");
        box.chmod("775", "etc/temper");
        var out = box.compare();

        aetherRed(out, "/etc/temper/admins is not root-only", "holds group docker (gid 998)", "sudo runas (ALL)");
    }

    @Test
    void notRootOnly_theNamesOfAListThatIsNotRootOnly_areNotBelieved() throws Exception {
        aetherAsTheOwnersLogin();
        admins("aether\n", "666");
        var out = box.compare();

        aetherRed(out, "/etc/temper/admins is not root-only", "holds group docker (gid 998)", "sudo runas (ALL)");
    }

    @Test
    void notRootOnly_aListThatIsALink_isUnread_neverBelieved() throws Exception {
        box.mutate(() -> {
            box.put("etc/temper/real-admins", "aether\n");
            Files.createSymbolicLink(box.root.resolve(ADMINS), Path.of("real-admins"));
        });
        var out = box.compare();

        assertThat(verdict(out, "AETHER")).as(out.out()).isEqualTo("unread");
        assertThat(lines(out, "AETHER")).contains("unread: aether: cannot read /etc/temper/admins");
    }

    /// F2: /etc/temper 0777 (every class writes it) is red and its list is not believed, as the group- or other-writable modes are.
    @Test
    void notRootOnly_theNamesOfAListInAWorldWritableDirectory_areNotBelieved() throws Exception {
        aetherAsTheOwnersLogin();
        admins("aether\n", "644");
        box.chmod("777", "etc/temper");
        var out = box.compare();

        aetherRed(out, "/etc/temper/admins is not root-only", "directory /etc/temper", "mode 777", "holds group docker (gid 998)");
    }

    /// C-V223-R2: the walk covers every directory on the path INCLUDING "/": a root directory 0777 is red, names "/", and its list is not believed.
    @Test
    void notRootOnly_theNamesOfAListUnderAWorldWritableRootDirectory_areNotBelieved() throws Exception {
        aetherAsTheOwnersLogin();
        admins("aether\n", "644");
        box.chmod("777", ".");
        var out = box.compare();

        aetherRed(out, "/etc/temper/admins is not root-only", "directory /:", "mode 777", "holds group docker (gid 998)");
    }

    /// F7: a FIFO at the list path is refused BEFORE it is opened (opening it for reading blocks until a writer comes): the read is
    /// unread in seconds, not a hang.
    @Test
    void notRegular_aFifoAtTheListPath_isUnread_andTheReadDoesNotHang() throws Exception {
        box.mutate(() -> {
            Files.createDirectories(box.root.resolve("etc/temper"));
            box.exec(List.of("/usr/bin/mkfifo", box.root.resolve(ADMINS).toString()));
        });
        var out = GateScripts.run(List.of(GateScripts.DRIFT_READ.toString()), box.env(), 30);

        assertThat(verdict(out, "AETHER")).as(out.out()).isEqualTo("unread");
        assertThat(lines(out, "AETHER")).as(out.out()).contains("unread: aether: cannot read /etc/temper/admins: not a regular file");
    }

    /// F7: libvirt and incus-admin members act as root (a VM or container with the host's disk): the table lists them like docker.
    @ParameterizedTest
    @ValueSource(strings = {"libvirt", "incus-admin"})
    void notListed_anAccountHoldingARootEquivalentGroupOfTheTable_isRed(String group) throws Exception {
        user("bob", 3002, "bob " + group, "3002 997");
        groupWithMembers(group, 997, "bob");
        admins("aether\n");

        aetherRed(box.compare(), "principal bob: holds group " + group, "(path: bob -> group " + group + ")");
    }

    @Test
    void rootOnly_aListNobodyButTheOwnerWrites_isNotRed() throws Exception {
        admins("aether\n", "600");

        aetherGreen(box.compare());
    }

    @Test
    void listed_aLineThatIsNotAnAccountName_isUnread_neverGreen() throws Exception {
        admins("aether\nnot a name\n");
        var out = box.compare();

        assertThat(verdict(out, "AETHER")).as(out.out()).isEqualTo("unread");
        assertThat(lines(out, "AETHER")).contains("unread: aether: /etc/temper/admins line 2 is not an account name");
    }

    // ---- (d) an empty list: aether, if present, is just another account -------------------------------------------
    @Test
    void emptyList_aetherWithALoginShell_linger_anUnlockedPassword_isGreen() throws Exception {
        box.mutate(() -> {
            box.put("etc/passwd",
                    Files.readString(box.root.resolve("etc/passwd")).replace("/home/aether:/usr/sbin/nologin", "/home/aether:/bin/bash"));
            box.put("etc/shadow", Files.readString(box.root.resolve("etc/shadow")).replace("aether:!:", "aether:$6$salt$hash:"));
            box.put("var/lib/systemd/linger/aether", "");
        });
        admins("");

        aetherGreen(box.compare());
    }

    @Test
    void emptyList_aetherWithAKeyACrontabAndALiveUnit_isGreen() throws Exception {
        box.mutate(() -> {
            box.put("home/aether/.ssh/authorized_keys", "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIPlaceholderPlaceholderPlaceholder1234 k\n");
            box.put("etc/crontab", "0 0 * * * aether job\n");
        });
        box.answer("units", box.log("units") + "k.service loaded active running x\n");
        box.answer("show", box.log("show") + "Id=k.service\nUser=aether\nActiveState=active\nUnitFileState=enabled\nFragmentPath=/etc/systemd/system/k.service\n\n");
        box.answer("atq", "7\tFri Dec  4 10:00:00 2026 a aether\n");
        admins("");

        aetherGreen(box.compare());
    }

    @Test
    void emptyList_nobodyMayRunAsAether_isNoLongerARule() throws Exception {
        user("bob", 3002, "bob", "3002");
        sudo("bob", "(aether) /bin/true");
        admins("");

        aetherGreen(box.compare());
    }

    @Test
    void absentList_aetherWithALoginShell_isGreen() throws Exception {
        box.mutate(() -> box.put("etc/passwd",
                                 Files.readString(box.root.resolve("etc/passwd")).replace("/home/aether:/usr/sbin/nologin", "/home/aether:/bin/bash")));

        aetherGreen(box.compare());
    }

    // ---- identity and membership are decided on numeric ids, through one canonical view (C-V223-R1) ----------------
    private void passwd(String line) throws Exception {
        box.mutate(() -> box.put("etc/passwd", Files.readString(box.root.resolve("etc/passwd")) + line + "\n"));
    }

    private void groupFile(String line) throws Exception {
        box.mutate(() -> box.put("etc/group", Files.readString(box.root.resolve("etc/group")) + line + "\n"));
    }

    /// temper's primary group is `group` (gid `gid`): the passwd line, the group file, `id -Gn` and the live pid all say so.
    private void temperPrimaryGroup(String group, int gid) throws Exception {
        box.mutate(() -> {
            box.put("etc/passwd", Files.readString(box.root.resolve("etc/passwd")).replace("temper:x:2001:2001", "temper:x:2001:" + gid));
            if (!Files.readString(box.root.resolve("etc/group")).contains(group + ":x:" + gid + ":")) {
                box.put("etc/group", Files.readString(box.root.resolve("etc/group")) + "%s:x:%d:\n".formatted(group, gid));
            }
            box.put("proc/100/status",
                    Files.readString(box.root.resolve("proc/100/status"))
                         .replace("Gid:\t2001\t2001\t2001\t2001", "Gid:\t%1$d\t%1$d\t%1$d\t%1$d".formatted(gid))
                         .replace("Groups:\t2001", "Groups:\t" + gid));
        });
        box.answer("id.temper", group + "\n");
    }

    /// (a) toor:x:0:0 is root under another name: red unless the owner listed it.
    @Test
    void aliasOfRoot_aSecondNameOfUid0_isRed_unlessListed() throws Exception {
        passwd("toor:x:0:0::/root:/bin/sh");
        admins("aether\n");

        aetherRed(box.compare(), "principal toor: account toor has uid 0, the uid of root");
    }

    @Test
    void aliasOfRoot_aSecondNameOfUid0_onTheList_isAllowed() throws Exception {
        passwd("toor:x:0:0::/root:/bin/sh");
        admins("aether\ntoor\n");

        aetherGreen(box.compare());
    }

    /// (b) temper2 shares temper's uid: it IS temper, so a name other than temper holding the uid is red unless listed. (Its primary gid is
    /// a group of its own: no group edge could make it red, only the uid.)
    @Test
    void aliasOfTemper_aSecondNameOfTempersUid_isRed() throws Exception {
        passwd("temper2:x:2001:2500::/home/temper2:/bin/sh");
        admins("aether\n");

        aetherRed(box.compare(), "principal temper2: account temper2 has uid 2001, the uid of temper");
    }

    /// (c) a sudo runas `#<uid>` resolves to the uid, not to whichever name of it sorts first (atemper sorts before temper).
    @Test
    void sudoRunasUid_ofTempersUid_isRed_whateverNameSortsFirst() throws Exception {
        passwd("atemper:x:2001:2500::/home/atemper:/bin/sh");
        user("bob", 3002, "bob", "3002");
        sudo("bob", "(#2001) /bin/true");
        admins("aether\n");

        aetherRed(box.compare(), "principal bob: sudo runas (#2001)");
    }

    /// (c') a sudo runas NAME resolves to its uid before the comparison: svc is temper's uid.
    @Test
    void sudoRunasName_ofANameOfTempersUid_isRed() throws Exception {
        passwd("svc:x:2001:2500::/home/svc:/bin/sh");
        user("bob", 3002, "bob", "3002");
        sudo("bob", "(svc) /bin/true");
        admins("aether\n");

        aetherRed(box.compare(), "principal bob: sudo runas (svc)");
    }

    /// (d) temper's primary group is docker: the primary group is no longer masked as `<primary>`.
    @Test
    void temperPrimaryGroup_docker_isRedInD1() throws Exception {
        temperPrimaryGroup("docker", 998);
        var out = box.compare();

        assertThat(verdict(out, "D1")).as(out.out()).isEqualTo("red");
        assertThat(lines(out, "D1")).as(out.out()).contains("new: temper:docker");
    }

    /// (e) the same for disk.
    @Test
    void temperPrimaryGroup_disk_isRedInD1() throws Exception {
        temperPrimaryGroup("disk", 6);
        var out = box.compare();

        assertThat(verdict(out, "D1")).as(out.out()).isEqualTo("red");
        assertThat(lines(out, "D1")).as(out.out()).contains("new: temper:disk");
    }

    /// (f) a passwd form the files-backend of glibc reads but this script does not interpret (a NIS `+` / `-` entry) is Unread, never skipped.
    @ParameterizedTest
    @ValueSource(strings = {"+bob:::::::", "+::::::", "+@staff", "-bob", "+bob:x:3000:3000::/h:/bin/sh"})
    void passwdForm_aCompatEntry_makesTheReadUnread(String line) throws Exception {
        passwd(line);
        admins("aether\n");
        var out = box.compare();

        assertThat(verdict(out, "AETHER")).as(out.out()).isEqualTo("unread");
        assertThat(lines(out, "AETHER")).as(out.out()).contains("unread: aether: /etc/passwd line ");
    }

    /// a uid or gid that glibc's strtoul reads (`+3000`) is read, so the account is asked sudo -l and is red; one it cannot read is Unread.
    @Test
    void passwdForm_aSignedUid_isRead_andTheAccountIsAsked() throws Exception {
        passwd("bob:x:+3000:3000::/home/bob:/bin/sh");
        sudo("bob", "(ALL) NOPASSWD: ALL");
        admins("aether\n");

        aetherRed(box.compare(), "principal bob: sudo runas (ALL)");
    }

    @ParameterizedTest
    @ValueSource(strings = {"bob:x:abc:3000::/h:/bin/sh", "bob:x:3000:::/h:/bin/sh", "bob:x:3000"})
    void passwdForm_aLineThatIsNoAccount_makesTheReadUnread(String line) throws Exception {
        passwd(line);
        admins("aether\n");
        var out = box.compare();

        assertThat(verdict(out, "AETHER")).as(out.out()).isEqualTo("unread");
        assertThat(lines(out, "AETHER")).as(out.out()).contains("unread: aether: /etc/passwd line ");
    }

    @Test
    void groupForm_aCompatEntry_makesTheReadUnread() throws Exception {
        groupFile("+:::");
        admins("aether\n");
        var out = box.compare();

        assertThat(verdict(out, "AETHER")).as(out.out()).isEqualTo("unread");
        assertThat(lines(out, "AETHER")).as(out.out()).contains("unread: aether: /etc/group line ");
    }
}
