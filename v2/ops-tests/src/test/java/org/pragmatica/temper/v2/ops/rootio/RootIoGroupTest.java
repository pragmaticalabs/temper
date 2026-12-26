package org.pragmatica.temper.v2.ops.rootio;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/// `root-io write --group NAME` (C-SH-PLAN 7a, lead interface 3): the file's group is set from a fixed list of one name, `temper`. Any other name is REFUSED and
/// nothing is written; `--mode` is still required. Every test is one input.
class RootIoGroupTest {
    static final int OK = 0;
    static final int USAGE = 2;
    static final int REFUSE = 12;
    static final String PATH = "/etc/temper/agent.env";

    @TempDir
    Path tmp;

    RootIoFixture fx;

    @BeforeEach
    void fixture() throws Exception {
        fx = new RootIoFixture(tmp);
        RootIoFixture.dir(fx.root.resolve("etc/temper"), "rwxr-xr-x");
    }

    private Path target() {
        return fx.root.resolve("etc/temper/agent.env");
    }

    private void assertNothingWritten() throws Exception {
        try (var list = Files.list(target().getParent())) {
            assertThat(list.toList()).as("<<the directory is untouched>>").isEmpty();
        }
    }

    /// A gid the test user may chown to and that is not its primary group, or the primary one when it has no other: with the primary gid the check is
    /// weaker (a missing chown is invisible), which the assertion message says.
    private int someGid() throws Exception {
        var primary = (Integer) Files.getAttribute(tmp, "unix:gid");
        var groups = HermeticProcess.start(new ProcessBuilder("id", "-G"));
        var text = new String(groups.getInputStream().readAllBytes()).trim();

        for (var g : text.split("\\s+")) {
            if (Integer.parseInt(g) != primary) {
                return Integer.parseInt(g);
            }
        }

        return primary;
    }

    @Test
    void theTemperGroupIsSetOnTheFileWithTheModeGiven() throws Exception {
        var gid = someGid();
        var out = fx.call().seamGid(gid).stdin("KEY=1\n").run("write", "--mode", "640", "--group", "temper", PATH);

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(target()).hasContent("KEY=1\n");
        assertThat(Files.getAttribute(target(), "unix:gid")).as("<<the file is in the group temper stands for>>").isEqualTo(gid);
        assertThat(Files.getPosixFilePermissions(target())).as("<<mode 640>>")
                                                           .isEqualTo(Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.GROUP_READ));
    }

    @Test
    void aRewriteReplacesTheFileAndKeepsTheGroup() throws Exception {
        var gid = someGid();

        assertThat(fx.call().seamGid(gid).stdin("A\n").run("write", "--mode", "640", "--group", "temper", PATH).rc()).isEqualTo(OK);

        var out = fx.call().seamGid(gid).stdin("B\n").run("write", "--mode", "640", "--group", "temper", PATH);

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(target()).hasContent("B\n");
        assertThat(Files.getAttribute(target(), "unix:gid")).isEqualTo(gid);
    }

    @ParameterizedTest
    @ValueSource(strings = {"root", "wheel", "docker", "aether", "Temper", "TEMPER", "temper ", " temper", "temper2", "temper\n", "0", "1000", "", "temper,docker", "temper:docker"})
    void aGroupOffTheListIsRefusedAndNothingIsWritten(String group) throws Exception {
        var out = fx.call().seamGid(someGid()).stdin("KEY=1\n").run("write", "--mode", "640", "--group", group, PATH);

        assertThat(out.rc()).as("<<the group list check refuses '" + group + "'>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause, not another enforcer's refusal>>").contains("is not on the list of groups write --group sets");
        assertNothingWritten();
    }

    @Test
    void aGroupOffTheListLeavesAnExistingFileAsItWas() throws Exception {
        var file = fx.file(PATH, "OLD\n");
        var out = fx.call().seamGid(someGid()).stdin("NEW\n").run("write", "--mode", "640", "--group", "root", PATH);

        assertThat(out.rc()).as("<<the list check refuses root>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause, not another enforcer's refusal>>").contains("is not on the list of groups write --group sets");
        assertThat(file).hasContent("OLD\n");
    }

    @Test
    void aGroupOffTheListIsRefusedBeforeAnyWalk() throws Exception {
        var out = fx.call().seamGid(someGid()).stdin("x").run("write", "--mode", "640", "--group", "root", "/nowhere/at/all");

        assertThat(out.rc()).as("<<the list check comes before the walk: REFUSE, not FAIL>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause, not another enforcer's refusal>>").contains("is not on the list of groups write --group sets");
    }

    @Test
    void theGroupWithoutAModeIsAUsageErrorAndNothingIsWritten() throws Exception {
        var out = fx.call().seamGid(someGid()).stdin("KEY=1\n").run("write", "--group", "temper", PATH);

        assertThat(out.rc()).as("<<--group needs --mode>> " + out.err()).isEqualTo(USAGE);
        assertNothingWritten();
    }

    @Test
    void theGroupWithAppendIsAUsageErrorAndNothingIsWritten() throws Exception {
        var out = fx.call().seamGid(someGid()).stdin("KEY=1\n").run("write", "--append", "--mode", "640", "--group", "temper", PATH);

        assertThat(out.rc()).as("<<--group and --append do not combine>> " + out.err()).isEqualTo(USAGE);
        assertNothingWritten();
    }

    @Test
    void aGroupWritableModeStaysRefusedWithTheGroup() throws Exception {
        var out = fx.call().seamGid(someGid()).stdin("KEY=1\n").run("write", "--mode", "660", "--group", "temper", PATH);

        assertThat(out.rc()).as("<<the mode rule is unchanged: group-writable is a usage error>> " + out.err()).isEqualTo(USAGE);
        assertNothingWritten();
    }

    @Test
    void theGroupNeedsAValueAndMayBeGivenOnce() throws Exception {
        assertThat(fx.call().stdin("x").run("write", "--mode", "640", PATH, "--group").rc()).as("<<--group wants a value>>").isEqualTo(USAGE);
        assertNothingWritten();
    }

    @Test
    void theSeamGidIsRefusedWithoutTheSeam() throws Exception {
        var out = fx.call().noSeam().raw(fx.rootIo.toString(), "--root", fx.root.toString(), "--seam-gid", "1", "canon");

        assertThat(out.rc()).as("<<--seam-gid needs the seam>> " + out.err()).isEqualTo(USAGE);
    }

    /// Without the seam's gid the name is looked up on the host. A host without a group `temper` has no gid to give: REFUSE and nothing is written.
    @Test
    void aTemperGroupTheHostDoesNotHaveIsRefusedAndNothingIsWritten() throws Exception {
        assumeFalse(Files.readString(Path.of("/etc/group")).lines().anyMatch(l -> l.startsWith("temper:")), "this host has a group temper");

        var out = fx.call().stdin("KEY=1\n").run("write", "--mode", "640", "--group", "temper", PATH);

        assertThat(out.rc()).as("<<no such group on the host: nothing is written>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause, not another enforcer's refusal>>").contains("this host has no group temper");
        assertNothingWritten();
    }
}
