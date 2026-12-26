package org.pragmatica.temper.v2.ops.update;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.zip.Deflater;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/// Enforcers MIRROR (mirror_trusted, update_mirror's fsck) and ANCESTOR (on_main): the commit root builds comes from a root-owned mirror and is on main there.
class UpdateMirrorTest {
    @TempDir
    Path tmp;

    @Test
    void aShaOffMainIsRefusedAndNothingIsBuilt() throws Exception {
        var fx = new UpdateFixture(tmp, false);
        var r = fx.run(fx.shas.get("side"));

        assertThat(r.rc()).as("<<side commit rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<side commit says why>>").contains("is not an ancestor of main");
        assertNothingBuiltOrInstalled(fx);
    }

    @Test
    void aShaThatNoMirrorObjectNamesIsRefused() throws Exception {
        var fx = new UpdateFixture(tmp, false);
        var r = fx.run("c".repeat(40));

        assertThat(r.rc()).as("<<unknown commit rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<unknown commit says why>>").contains("is not an ancestor of main");
        assertNothingBuiltOrInstalled(fx);
    }

    @Test
    void anOlderCommitOfMainIsAccepted() throws Exception {
        var fx = new UpdateFixture(tmp, false);
        var r = fx.run(fx.shas.get("base"));

        assertThat(r.rc()).as("<<older main commit rc>> %s", r.out()).isZero();
        assertThat(fx.log("install.log")).as("<<older main commit installed its own tip>>").contains("--tip " + fx.shas.get("base"));
    }

    @Test
    void theMirrorIsCreatedByTheScriptWhenAbsentAndHoldsMain() throws Exception {
        var fx = new UpdateFixture(tmp, false);
        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<first run rc>> %s", r.out()).isZero();
        assertThat(fx.root.resolve("var/lib/temper-update/temper.git/HEAD")).as("<<mirror exists>>").exists();
    }

    /// A detached `git maintenance` makes and removes objects/maintenance.lock while the script walks the mirror, and a file that vanishes during the walk refuses the run.
    @Test
    void noGitCallOfARunStartsBackgroundMaintenance() throws Exception {
        var fx = new UpdateFixture(tmp, false);
        var trace = tmp.resolve("git-trace.log");
        var git = tmp.resolve("tools/git");
        var real = git.toRealPath();

        Files.delete(git);
        Files.writeString(git, "#!/bin/sh\nGIT_TRACE='" + trace + "' exec '" + real + "' \"$@\"\n");
        Files.setPosixFilePermissions(git, java.nio.file.attribute.PosixFilePermissions.fromString("rwxr-xr-x"));

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<traced run rc>> %s", r.out()).isZero();
        assertThat(Files.readString(trace)).as("<<the fetch is traced, no maintenance is started>>")
                                           .contains(" fetch --no-tags")
                                           .doesNotContain("maintenance run")
                                           .doesNotContain("gc --auto");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/var/lib/temper-update/temper.git", "/var/lib/temper-update/temper.git/objects", "/var/lib/temper-update/temper.git/objects/*/*",
                            "/var/lib/temper-update/temper.git/refs/heads/main", "/var/lib/temper-update/temper.git/config", "/var/lib/temper-update"})
    void aMirrorEntryNotOwnedByTheTrustedUidIsRefused(String pattern) throws Exception {
        var fx = new UpdateFixture(tmp, true);

        fx.foreign(pattern);

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<foreign mirror %s rc>> %s", pattern, r.out()).isEqualTo(3);
        assertNothingBuiltOrInstalled(fx);
    }

    @Test
    void aGroupWritableMirrorObjectIsRefused() throws Exception {
        var fx = new UpdateFixture(tmp, true);

        try (var s = Files.walk(fx.root.resolve("var/lib/temper-update/temper.git/objects"))) {
            fx.addMode(s.filter(Files::isRegularFile).findFirst().orElseThrow(), PosixFilePermission.GROUP_WRITE);
        }

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<group-writable object rc>> %s", r.out()).isEqualTo(3);
        assertNothingBuiltOrInstalled(fx);
    }

    @Test
    void aLinkInsideTheMirrorIsRefused() throws Exception {
        var fx = new UpdateFixture(tmp, true);

        Files.createSymbolicLink(fx.root.resolve("var/lib/temper-update/temper.git/objects/info-link"), Path.of("/etc"));

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<link in mirror rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<link in mirror named>>").contains("is a link");
        assertNothingBuiltOrInstalled(fx);
    }

    @Test
    void aTamperedMirrorObjectIsRefused() throws Exception {
        var fx = new UpdateFixture(tmp, true);
        var hex = fx.main();
        var object = fx.root.resolve("var/lib/temper-update/temper.git/objects/" + hex.substring(0, 2) + "/" + hex.substring(2));

        assertThat(object).as("<<the commit is a loose object the test can tamper with>>").exists();
        Files.setPosixFilePermissions(object, java.util.Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
        Files.write(object, zlib("commit 5\0evil\n"));

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<tampered object rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<tampered object says fsck>>").contains("git fsck");
        assertNothingBuiltOrInstalled(fx);
    }

    static byte[] zlib(String text) {
        var d = new Deflater();
        var buf = new byte[256];

        d.setInput(text.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
        d.finish();
        return java.util.Arrays.copyOf(buf, d.deflate(buf));
    }

    static void assertNothingBuiltOrInstalled(UpdateFixture fx) throws Exception {
        assertThat(fx.log("tools.log")).as("<<no build user, no build>>").isEmpty();
        assertThat(fx.log("install.log")).as("<<nothing installed>>").isEmpty();
        assertThat(fx.buildUsers()).as("<<no build user account>>").isEmpty();
    }
}
