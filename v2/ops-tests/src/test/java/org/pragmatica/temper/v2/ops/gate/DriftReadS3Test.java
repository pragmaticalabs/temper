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
