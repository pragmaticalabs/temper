package org.pragmatica.temper.v2.ops.gate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;


/// C-V276-R3: S3's temper paths are the installers' one write table (ops/v2/lib/install-writes), read with every ancestor through drift-read's one chain walk
/// (the walk D9 uses), and every POSIX ACL class that can grant write is judged. Inputs pd1-pd4 are v276d's probes; the ACL arms kill v276d's m1 and m2.
class DriftReadS3PathsTest {
    private DriftFixture box;

    @BeforeEach
    void aHostWithNoBaseline() throws Exception {
        box = DriftFixture.create();
    }

    @AfterEach
    void removeTheHost() throws Exception {
        box.close();
    }

    private static void assertRedNaming(GateScripts.Out out, String tag, String finding) {
        assertThat(out.rc()).as("<<%s rc>> %s%s", tag, out.out(), out.err()).isEqualTo(82);
        assertThat(out.out()).as("<<%s names %s>>", tag, finding).contains(finding);
    }

    @Test
    void s3_theSshdDropInTheProvisionerWritesWorldWritable_isRed() throws Exception {
        box.mutate(() -> box.put("etc/ssh/sshd_config.d/90-temper-login.conf", "Match User temper\nAuthorizedKeysFile /etc/ssh/authorized_keys/%u\n"));
        box.chmod("0666", "etc/ssh/sshd_config.d/90-temper-login.conf");

        assertRedNaming(box.run("s3"), "pd1 sshd drop-in", "temper path /etc/ssh/sshd_config.d/90-temper-login.conf is writable by anyone");
    }

    @Test
    void s3_theAuthorizedKeysDirectoryWorldWritable_isRed() throws Exception {
        box.mutate(() -> box.put("etc/ssh/authorized_keys/temper", "ssh-ed25519 AAAA k\n"));
        box.chmod("0777", "etc/ssh/authorized_keys");

        assertRedNaming(box.run("s3"), "pd2 authorized_keys dir", "temper path /etc/ssh/authorized_keys is writable by anyone");
    }

    @Test
    void s3_theSudoersDirectoryWorldWritable_isRed() throws Exception {
        box.mutate(() -> box.put("etc/sudoers.d/temper-gate", "temper ALL=(root) NOPASSWD: /usr/local/lib/temper-v2/gate/temper-gate\n"));
        box.chmod("0440", "etc/sudoers.d/temper-gate");
        box.chmod("0777", "etc/sudoers.d");

        assertRedNaming(box.run("s3"), "pd3 sudoers.d dir", "temper path /etc/sudoers.d is writable by anyone");
    }

    /// Before the provisioner ran there is no temper-gate file: the directory it will be written into is still read (an ancestor of a row).
    @Test
    void s3_theSudoersDirectoryWorldWritableBeforeAnyFileIsWritten_isRed() throws Exception {
        box.mutate(() -> box.put("etc/sudoers.d/README", "stock\n"));
        box.chmod("0777", "etc/sudoers.d");

        assertRedNaming(box.run("s3"), "pd3 sudoers.d dir, no temper-gate yet", "temper path /etc/sudoers.d is writable by anyone");
    }

    @Test
    void s3_theInstalledTreesParentWorldWritable_isRed() throws Exception {
        box.chmod("0777", "usr/local/lib");

        assertRedNaming(box.run("s3"), "pd4 /usr/local/lib", "temper path /usr/local/lib is writable by anyone");
    }

    /// An access ACL on /etc/temper, as the kernel stores it (version 2, 8 byte entries): user_obj rwx, group_obj r-x, mask rwx and `extra` entries.
    private void aclOnEtcTemper(String extra, int other) throws Exception {
        var code = "import os,struct,sys\n"
                   + "e=lambda t,p,i:struct.pack('<HHI',t,p,i)\n"
                   + "a=struct.pack('<I',2)+e(1,7,0xffffffff)+e(4,5,0xffffffff)" + extra + "+e(0x10,7,0xffffffff)+e(0x20," + other + ",0xffffffff)\n"
                   + "os.setxattr(sys.argv[1],'system.posix_acl_access',a)\n";
        var out = GateScripts.run(List.of("/usr/bin/python3", "-I", "-c", code, box.root.resolve("etc/temper").toString()), Map.of());

        assumeTrue(out.rc() == 0, "the test filesystem takes no POSIX ACL: " + out.err());
    }

    /// An ACL GROUP entry (tag 8) granting rw to gid 2002, aether's primary group: aether holds it. The owning group's entry grants no write, so only the
    /// named-group arm can see it (v276d m1 drops that arm).
    @Test
    void s3_anAclGroupEntryGrantingWriteToAForeignGroup_isRed() throws Exception {
        aclOnEtcTemper("+e(8,6,2002)", 5);

        assertRedNaming(box.run("s3"), "acl group", "temper path /etc/temper is writable by aether (ACL group 2002");
    }

    /// An ACL OTHER entry (tag 0x20) granting write: anyone (v276d m2 drops that arm).
    @Test
    void s3_anAclOtherEntryGrantingWrite_isRed() throws Exception {
        aclOnEtcTemper("", 7);

        assertRedNaming(box.run("s3"), "acl other", "temper path /etc/temper is writable by anyone (other-write");
    }

    /// No table handed: the temper paths cannot be named, so S3 is unread (83), never green.
    @Test
    void s3_withoutTheInstallerWriteTable_isUnreadNeverGreen() throws Exception {
        var env = new HashMap<>(box.env());

        env.remove("DRIFT_INSTALL_WRITES");

        var out = GateScripts.run(List.of(GateScripts.DRIFT_READ.toString(), "s3"), env);

        assertThat(out.rc()).as("<<no table rc>> %s%s", out.out(), out.err()).isEqualTo(83);
        assertThat(out.out()).as("<<no table names it>>").contains("no installer write table");
    }
}
