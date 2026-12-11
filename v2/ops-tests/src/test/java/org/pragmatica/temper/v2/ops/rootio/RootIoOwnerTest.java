package org.pragmatica.temper.v2.ops.rootio;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.temper.v2.ops.DockerRootForms;
import org.pragmatica.temper.v2.ops.DockerRootForms.Form;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/// `root-io mkdir --mode OCT --owner NAME PATH` (D1): a NEW directory whose owner is set from a fixed list of one name, `temper`. Any other name is REFUSED and nothing is
/// made. A test is not root, so the owner it can set is its own uid: the seam names a foreign uid for the one case that proves the chown is attempted.
class RootIoOwnerTest {
    static final int OK = 0;
    static final int USAGE = 2;
    static final int FAIL = 13;
    static final int REFUSE = 12;
    static final String PATH = "/var/lib/temper-docker";

    @TempDir
    Path tmp;

    RootIoFixture fx;

    @BeforeEach
    void fixture() throws Exception {
        fx = new RootIoFixture(tmp);
        RootIoFixture.dir(fx.root.resolve("var"), "rwxr-xr-x");
        RootIoFixture.dir(fx.root.resolve("var/lib"), "rwxr-xr-x");
    }

    private Path target() {
        return fx.root.resolve("var/lib/temper-docker");
    }

    private int myUid() throws Exception {
        return (Integer) Files.getAttribute(tmp, "unix:uid");
    }

    @Test
    void theDirectoryIsMadeAtTheModeGivenAndOwnedByTheListedUser() throws Exception {
        var out = fx.call().seamOwner(myUid()).run("mkdir", "--mode", "700", "--owner", "temper", PATH);

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(target()))).isEqualTo("rwx------");
        assertThat(Files.getAttribute(target(), "unix:uid")).as("<<the owner is the uid temper stands for>>").isEqualTo(myUid());
    }

    @Test
    void theChownIsAttemptedAndAFailureIsAFailNeverASilentRootOwnedDirectory() throws Exception {
        assumeFalse(myUid() == 0, "root may chown to any uid");

        var out = fx.call().seamOwner(myUid() + 1).run("mkdir", "--mode", "700", "--owner", "temper", PATH);

        assertThat(out.rc()).as("<<chown to a foreign uid is refused by the kernel: FAIL, with the directory named as may-have-changed>> " + out.err()).isEqualTo(FAIL);
    }

    @ParameterizedTest
    @ValueSource(strings = {"root", "aether", "temper2", ""})
    void anOwnerOffTheListIsRefusedAndNothingIsMade(String name) throws Exception {
        var out = fx.call().seamOwner(myUid()).run("mkdir", "--mode", "700", "--owner", name, PATH);

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(Files.exists(target())).as("<<nothing was made>>").isFalse();
    }

    @Test
    void anExistingDirectoryIsAFailAndLeftAsItIs() throws Exception {
        RootIoFixture.dir(target(), "rwxr-xr-x");

        var out = fx.call().seamOwner(myUid()).run("mkdir", "--mode", "700", "--owner", "temper", PATH);

        assertThat(out.rc()).as(out.err()).isEqualTo(FAIL);
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(target()))).as("<<mode untouched>>").isEqualTo("rwxr-xr-x");
    }

    @Test
    void ownerNeedsAModeAndDoesNotCombineWithParents() throws Exception {
        assertThat(fx.call().seamOwner(myUid()).run("mkdir", "--owner", "temper", PATH).rc()).as("<<no --mode>>").isEqualTo(USAGE);
        assertThat(fx.call().seamOwner(myUid()).run("mkdir", "-p", "--mode", "700", "--owner", "temper", PATH).rc()).as("<<with -p>>").isEqualTo(USAGE);
        assertThat(Files.exists(target())).isFalse();
    }

    @Test
    void thePlanModeRefusesIt() throws Exception {
        var out = fx.call().seamOwner(myUid()).run("--plan", "mkdir", "--mode", "700", "--owner", "temper", PATH);

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(Files.exists(target())).isFalse();
    }

    static Stream<Form> forms() {
        return DockerRootForms.all().stream();
    }

    private List<String> everythingUnderTheRoot() throws Exception {
        try (var all = Files.walk(fx.root)) {
            return all.map(p -> fx.root.relativize(p) + " " + p.toFile().length() + " " + p.toFile().lastModified()).sorted().collect(Collectors.toList());
        }
    }

    @ParameterizedTest
    @MethodSource("forms")
    void thePathFormIsTheSameOneSeedHostAcceptsAndARefusalLeavesNothingOnDisk(Form form) throws Exception {
        var before = everythingUnderTheRoot();
        var out = fx.call().seamOwner(myUid()).run("mkdir", "--mode", "700", "--owner", "temper", form.input());

        if (form.accepted()) {
            assertThat(out.rc()).as(form + ": " + out.err()).isEqualTo(OK);
        } else {
            assertThat(out.rc()).as(form + ": " + out.err()).isEqualTo(REFUSE);
            assertThat(everythingUnderTheRoot()).as("<<" + form + ": nothing on disk>>").isEqualTo(before);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"4700", "2700", "1700", "7700", "4000", "6755"})
    void aModeWithSetuidSetgidOrStickyIsRefusedWithAnOwnerAndNothingIsMade(String mode) throws Exception {
        var before = everythingUnderTheRoot();
        var out = fx.call().seamOwner(myUid()).run("mkdir", "--mode", mode, "--owner", "temper", PATH);

        assertThat(out.rc()).as(mode + ": " + out.err()).isEqualTo(REFUSE);
        assertThat(Files.exists(target())).as("<<no directory>>").isFalse();
        assertThat(everythingUnderTheRoot()).as("<<nothing on disk>>").isEqualTo(before);
    }

    @Test
    void aGroupOrOtherWritableModeStaysRefusedWithAnOwner() throws Exception {
        var out = fx.call().seamOwner(myUid()).run("mkdir", "--mode", "770", "--owner", "temper", PATH);

        assertThat(out.rc()).as(out.err()).isNotEqualTo(OK);
        assertThat(Files.exists(target())).isFalse();
    }

    /// The last directory is never opened before the mkdir: an existing one the walk would REFUSE (group-writable) is the mkdir's EEXIST, a FAIL, and unchanged.
    @Test
    void anExistingGroupWritableDirectoryIsAFailNotARefusalAndLeftAsItIs() throws Exception {
        RootIoFixture.dir(target(), "rwxrwxr-x");

        var out = fx.call().seamOwner(myUid()).run("mkdir", "--mode", "700", "--owner", "temper", PATH);

        assertThat(out.rc()).as(out.err()).isEqualTo(FAIL);
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(target()))).as("<<mode untouched>>").isEqualTo("rwxrwxr-x");
    }

    @Test
    void aSymlinkAtTheTargetIsAFailAndNeitherItNorItsTargetChanges() throws Exception {
        var elsewhere = RootIoFixture.dir(fx.root.resolve("elsewhere"), "rwxr-xr-x");

        Files.createSymbolicLink(target(), elsewhere);

        var out = fx.call().seamOwner(myUid()).run("mkdir", "--mode", "700", "--owner", "temper", PATH);

        assertThat(out.rc()).as(out.err()).isEqualTo(FAIL);
        assertThat(Files.readSymbolicLink(target())).isEqualTo(elsewhere);
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(elsewhere))).as("<<link target untouched>>").isEqualTo("rwxr-xr-x");
    }

    @Test
    void aDirectoryMadeBetweenTheWalkAndTheMkdirIsAFailAndLeftUnchanged() throws Exception {
        var out = fx.call().seamOwner(myUid()).mkdirRace("temper-docker").run("mkdir", "--mode", "700", "--owner", "temper", PATH);

        assertThat(out.rc()).as("<<the final mkdir's EEXIST is the FAIL: " + out.err() + ">>").isEqualTo(FAIL);
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(target()))).as("<<mode untouched: never chmod a directory not just made>>").isEqualTo("rwxr-xr-x");
        assertThat(Files.exists(target().resolve("victim"))).as("<<content untouched>>").isTrue();
        assertThat(Files.getAttribute(target(), "unix:uid")).as("<<owner untouched>>").isEqualTo(myUid());
    }
}
