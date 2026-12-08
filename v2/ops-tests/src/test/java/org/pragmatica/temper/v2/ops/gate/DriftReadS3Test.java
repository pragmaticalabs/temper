package org.pragmatica.temper.v2.ops.gate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;


/// C-SH-PLAN 17: `drift-read s3` is the AETHER class alone, the predicate the provisioner asks BEFORE it provisions a host (bigbang-plan section 2 S3: no other
/// identity holds privilege over temper). No baseline, no other class, and uid temper need not exist yet. The provisioner loads this same script from the tip
/// commit (ProvisionSeedTest); the reader's own verdicts are tested here against the fake root of DriftFixture.
class DriftReadS3Test {
    private DriftFixture box;

    @BeforeEach
    void aHostWithNoBaseline() throws Exception {
        box = DriftFixture.create();
    }

    @AfterEach
    void removeTheHost() throws Exception {
        box.close();
    }

    /// `aether` joins group temper (the second member), in every form the reader may take: the group file and the `id` answers.
    private void aetherJoinsGroupTemper() throws Exception {
        box.mutate(() -> box.put("etc/group", Files.readString(box.root.resolve("etc/group")).replace("temper:x:2001:\n", "temper:x:2001:aether\n")));
        box.answer("id.aether", "aether temper\n");
        box.answer("idn.aether", "2002 2001\n");
    }

    private static void assertRedNamingGroupTemper(GateScripts.Out out) {
        assertThat(out.rc()).as("<<s3 second member rc>> %s%s", out.out(), out.err()).isEqualTo(82);
        assertThat(out.out()).as("<<s3 second member verdict>>").startsWith("drift-read s3: red").contains("temper");
    }

    @Test
    void s3_aHostWhereNoOtherIdentityHoldsPrivilege_isGreenWithNoBaseline() throws Exception {
        assertThat(Files.readString(box.root.resolve("etc/passwd"))).as("aether is present").contains("aether:");

        var out = box.run("s3");

        assertThat(out.rc()).as("rc of\n%s%s", out.out(), out.err()).isZero();
        assertThat(out.out()).startsWith("drift-read s3: green");
    }

    @Test
    void s3_aSecondMemberInGroupTemper_isRedNamingIt() throws Exception {
        aetherJoinsGroupTemper();

        assertRedNamingGroupTemper(box.run("s3"));
    }

    @Test
    void s3_whenUserTemperIsNotProvisionedYet_aGreenHostIsStillGreen() throws Exception {
        removeTemperAccount();

        var out = box.run("s3");

        assertThat(out.rc()).as("rc of\n%s%s", out.out(), out.err()).isZero();
        assertThat(out.out()).startsWith("drift-read s3: green");
    }

    @Test
    void s3_whenUserTemperIsNotProvisionedYet_aSecondMemberOfAGroupNamedTemperIsStillRed() throws Exception {
        removeTemperAccount();
        box.mutate(() -> box.put("etc/group", Files.readString(box.root.resolve("etc/group")) + "temper:x:2001:aether\n"));
        box.answer("id.aether", "aether temper\n");
        box.answer("idn.aether", "2002 2001\n");

        assertRedNamingGroupTemper(box.run("s3"));
    }

    /// aether is in no local file, and the other NSS source cannot be asked (`getent` fails with rc 3, an unreachable backend: not rc 2, "no such key").
    /// The reader must call that UNREAD (rc 83, never green): it replaces the provisioner's own S4 read of aether (C-SH-PLAN 17; the read the refusal at
    /// temper-provision:307-308 made). A getent failure read as an absence would pass a host whose aether could not be seen.
    @Test
    void s3_whenAetherIsInNoFileAndGetentFails_isUnreadRc83_neverGreen() throws Exception {
        box.mutate(() -> {
            box.put("etc/passwd", dropLines("etc/passwd", "aether:"));
            box.put("etc/shadow", dropLines("etc/shadow", "aether:"));
            box.put("etc/nsswitch.conf", "passwd: files sss\nshadow: files sss\ngroup: files sss\n");
        });
        box.tool("getent", "echo 'getent: backend unreachable' >&2; exit 3");

        var out = box.run("s3");

        assertThat(out.rc()).as("<<s3 getent failure rc>> %s%s", out.out(), out.err()).isEqualTo(83);
        assertThat(out.out()).as("<<s3 getent failure verdict>>").startsWith("drift-read s3: unread").contains("getent");
    }

    private void removeTemperAccount() throws Exception {
        box.mutate(() -> {
            box.put("etc/passwd", dropLines("etc/passwd", "temper:"));
            box.put("etc/group", dropLines("etc/group", "temper:"));
            box.put("etc/shadow", dropLines("etc/shadow", "temper:"));
        });
    }

    private String dropLines(String rel, String prefix) throws Exception {
        return String.join("\n", Files.readAllLines(box.root.resolve(rel)).stream().filter(l -> !l.startsWith(prefix)).toList()) + "\n";
    }

    // ---- C-V276-R1 1: write on the paths v2's installers own (C-SH-PLAN 17, third class) ------------------------------------------

    private void assertRedNamingTemperPath(GateScripts.Out out, String path) {
        assertThat(out.rc()).as("<<s3 temper path rc>> %s%s", out.out(), out.err()).isEqualTo(82);
        assertThat(out.out()).as("<<s3 temper path verdict>>").startsWith("drift-read s3: red").contains("temper path " + path + " is writable");
    }

    @Test
    void s3_etcTemperWritableByEveryone_isRed() throws Exception {
        box.chmod("0777", "etc/temper");

        assertRedNamingTemperPath(box.run("s3"), "/etc/temper");
    }

    @Test
    void s3_homeTemperWritableByEveryone_isRed() throws Exception {
        box.put("home/temper/.keep", "");
        box.chmod("0777", "home/temper");

        assertRedNamingTemperPath(box.run("s3"), "/home/temper");
    }

    @Test
    void s3_aFileUnderTheInstalledTreeWritableByEveryone_isRed() throws Exception {
        box.chmod("0666", "usr/local/lib/temper-v2/gate/temper-gate");

        assertRedNamingTemperPath(box.run("s3"), "/usr/local/lib/temper-v2/gate/temper-gate");
    }

    @Test
    void s3_aGroupWriteWithAForeignMember_isRedAndTheSameGroupWithoutOneIsGreen() throws Exception {
        var gid = Files.getAttribute(box.root.resolve("etc/temper"), "unix:gid");

        box.chmod("0775", "etc/temper");
        box.mutate(() -> box.put("etc/group", Files.readString(box.root.resolve("etc/group")) + "builders:x:" + gid + ":\n"));

        var control = box.run("s3");

        assertThat(control.rc()).as("<<s3 group write, no member: green>> %s%s", control.out(), control.err()).isZero();

        box.mutate(() -> box.put("etc/group", Files.readString(box.root.resolve("etc/group")).replace("builders:x:" + gid + ":\n", "builders:x:" + gid + ":aether\n")));

        assertRedNamingTemperPath(box.run("s3"), "/etc/temper");
    }

    /// A POSIX ACL entry (user, perm rw) on /etc/temper: `uid` is written into the xattr as the kernel stores it (version 2, 8 byte entries, mask rwx).
    private void aclUserOnEtcTemper(int uid) throws Exception {
        var code = "import os,struct,sys\n"
                   + "e=lambda t,p,i:struct.pack('<HHI',t,p,i)\n"
                   + "a=struct.pack('<I',2)+e(1,7,0xffffffff)+e(2,6,int(sys.argv[2]))+e(4,5,0xffffffff)+e(0x10,7,0xffffffff)+e(0x20,5,0xffffffff)\n"
                   + "os.setxattr(sys.argv[1],'system.posix_acl_access',a)\n";
        var out = GateScripts.run(List.of("/usr/bin/python3", "-I", "-c", code, box.root.resolve("etc/temper").toString(), Integer.toString(uid)), java.util.Map.of());

        assumeTrue(out.rc() == 0, "the test filesystem takes no POSIX ACL: " + out.err());
    }

    @Test
    void s3_anAclEntryGivingAnotherUserWrite_isRed() throws Exception {
        aclUserOnEtcTemper(2002);

        assertRedNamingTemperPath(box.run("s3"), "/etc/temper");
    }

    @Test
    void s3_anAclEntryGivingTemperWrite_isGreen() throws Exception {
        aclUserOnEtcTemper(2001);

        var out = box.run("s3");

        assertThat(out.rc()).as("<<s3 acl temper: green>> %s%s", out.out(), out.err()).isZero();
    }

    /// The foreign-owner class: nobody can chown inside a fake root, so the root's own uid is named another one (DRIFT_ROOT_UID, the reader's seam beside
    /// DRIFT_ROOT): every path the runner owns is then owned by an identity that is neither root nor temper.
    @Test
    void s3_aTemperPathOwnedByAnotherIdentity_isRedAndOwnedByRootIsGreen() throws Exception {
        var uid = Files.getAttribute(box.root.resolve("etc/temper"), "unix:uid");
        var env = new java.util.HashMap<>(box.env());

        env.put("DRIFT_ROOT_UID", Integer.toString((Integer) uid + 1));

        var red = GateScripts.run(List.of(GateScripts.DRIFT_READ.toString(), "s3"), env);

        assertThat(red.rc()).as("<<s3 foreign owner rc>> %s%s", red.out(), red.err()).isEqualTo(82);
        assertThat(red.out()).as("<<s3 foreign owner verdict>>").contains("temper path /etc/temper is writable by uid:" + uid);

        var green = box.run("s3");

        assertThat(green.rc()).as("<<s3 owner is root: green>> %s%s", green.out(), green.err()).isZero();
    }

    @Test
    void s3_readsNoOtherClass() throws Exception {
        var out = box.run("s3");

        assertThat(out.out()).as("no class line but the verdict").doesNotContain("MOUNTS").doesNotContain("D1 ").doesNotContain("D5 ");
    }

    @Test
    void anArgumentAfterS3_isStillRefusedWithNothingOnStdout() throws Exception {
        var out = box.run("s3", "x");

        assertThat(out.rc()).isEqualTo(83);
        assertThat(out.out()).isEmpty();
    }

    /// The predicate always false (`return 0` in s3): the second-member arm above must go red on it, by its own assertion.
    @Test
    void anS3ThatAlwaysAnswersGreenIsKilledByTheSecondMemberArm() throws Exception {
        var original = Files.readString(GateScripts.DRIFT_READ);
        var from = "    return 82 if o.rules else (83 if o.unread else 0)\n";

        assertThat(original).as("the anchor exists").contains(from);
        aetherJoinsGroupTemper();

        var mutant = Files.createTempFile("drift-read-mutant", "");

        try {
            Files.writeString(mutant, original.replace(from, "    return 0\n"));
            Files.setPosixFilePermissions(mutant, PosixFilePermissions.fromString("rwxr-xr-x"));

            var out = GateScripts.run(List.of(mutant.toString(), "s3"), box.env());

            assertThatThrownBy(() -> assertRedNamingGroupTemper(out)).as("the mutant goes red").isInstanceOf(AssertionError.class).hasMessageContaining("s3 second member rc");
        } finally {
            Files.deleteIfExists(mutant);
        }
    }
}
