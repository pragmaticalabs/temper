package org.pragmatica.temper.v2.ops.rootio;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/// `root-io symlink TARGET LINK` (C-SH-PLAN 7b): an atomic create-or-replace of a symlink at LINK, which must be on the fixed SYMLINKS list (W4 and W9
/// of the seed-host plan), with a TARGET that list allows for that link. Every test is one input.
class RootIoSymlinkTest {
    static final int OK = 0;
    static final int USAGE = 2;
    static final int REFUSE = 12;
    static final String SEED = "/srv/temper/m2-seed";
    static final String WANTS = "/etc/systemd/user/default.target.wants/temper-docker.service";

    @TempDir
    Path tmp;

    RootIoFixture fx;

    @BeforeEach
    void fixture() throws Exception {
        fx = new RootIoFixture(tmp);
    }

    private Path dirs(String path) throws Exception {
        var dir = fx.root;

        for (var part : path.substring(1).split("/")) {
            dir = RootIoFixture.dir(dir.resolve(part), "rwxr-xr-x");
        }

        return dir;
    }

    private Path seedLink() {
        return fx.root.resolve("srv/temper/m2-seed");
    }

    private void assertNothingElse(Path dir, String... names) throws Exception {
        try (var list = Files.list(dir)) {
            assertThat(list.map(p -> p.getFileName().toString()).sorted().toList()).as("<<the directory holds only " + String.join(",", names) + ">>")
                                                                                   .containsExactly(names);
        }
    }

    @Test
    void theSeedLinkIsCreatedWithItsRelativeTarget() throws Exception {
        dirs("/srv/temper");

        var out = fx.call().run("symlink", "m2-seed-20261207T000000Z", SEED);

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(Files.readSymbolicLink(seedLink())).as("<<the link holds the relative target>>").isEqualTo(Path.of("m2-seed-20261207T000000Z"));
        assertNothingElse(fx.root.resolve("srv/temper"), "m2-seed");
    }

    @Test
    void theDockerWantsLinkIsCreatedWithItsOneTarget() throws Exception {
        dirs("/etc/systemd/user/default.target.wants");

        var out = fx.call().run("symlink", "../temper-docker.service", WANTS);

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(Files.readSymbolicLink(fx.root.resolve("etc/systemd/user/default.target.wants/temper-docker.service"))).as("<<W4 holds ../temper-docker.service>>")
                                                                                                                         .isEqualTo(Path.of("../temper-docker.service"));
    }

    static final String CONTROLLER = "/srv/temper/controller";
    static final String SHA = "0123456789abcdef0123456789abcdef01234567";

    @Test
    void theControllerLinkIsCreatedWithAControllerShaTarget() throws Exception {
        var dir = dirs("/srv/temper");
        var out = fx.call().run("symlink", "controller-" + SHA, CONTROLLER);

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(Files.readSymbolicLink(dir.resolve("controller"))).as("<<the link holds the sibling name>>").isEqualTo(Path.of("controller-" + SHA));
        assertNothingElse(dir, "controller");
    }

    @ParameterizedTest
    @ValueSource(strings = {"controller", "controller-", "controller-0123", "controller-0123456789ABCDEF0123456789ABCDEF01234567", "controller-0123456789abcdef0123456789abcdef012345678",
                            "controller-0123456789abcdef0123456789abcdef0123456g", "m2-seed-a", "../controller-0123456789abcdef0123456789abcdef01234567",
                            "/srv/temper/controller-0123456789abcdef0123456789abcdef01234567", "controller-0123456789abcdef0123456789abcdef01234567/",
                            "controller-0123456789abcdef0123456789abcdef01234567\n", " controller-0123456789abcdef0123456789abcdef01234567", ".."})
    void aControllerTargetThatIsNotAControllerShaIsRefusedAndNothingIsCreated(String target) throws Exception {
        var dir = dirs("/srv/temper");
        var out = fx.call().run("symlink", target, CONTROLLER);

        assertThat(out.rc()).as("<<the controller target check refuses '" + target + "'>> " + out.err()).isEqualTo(REFUSE);
        assertNothingElse(dir);
    }

    @Test
    void aControllerLinkIsReplacedAtomically() throws Exception {
        var dir = dirs("/srv/temper");

        Files.createSymbolicLink(dir.resolve("controller"), Path.of("controller-" + "f".repeat(40)));

        var out = fx.call().run("symlink", "controller-" + SHA, CONTROLLER);

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(Files.readSymbolicLink(dir.resolve("controller"))).isEqualTo(Path.of("controller-" + SHA));
        assertNothingElse(dir, "controller");
    }

    @Test
    void anExistingLinkIsReplacedAndNoTemporaryNameIsLeft() throws Exception {
        var dir = dirs("/srv/temper");

        Files.createSymbolicLink(seedLink(), Path.of("m2-seed-old"));

        var out = fx.call().run("symlink", "m2-seed-new", SEED);

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(Files.readSymbolicLink(seedLink())).as("<<the link was replaced>>").isEqualTo(Path.of("m2-seed-new"));
        assertNothingElse(dir, "m2-seed");
    }

    @Test
    void aRerunWithTheSameTargetIsOk() throws Exception {
        dirs("/srv/temper");
        assertThat(fx.call().run("symlink", "m2-seed-a", SEED).rc()).isEqualTo(OK);

        var out = fx.call().run("symlink", "m2-seed-a", SEED);

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(Files.readSymbolicLink(seedLink())).isEqualTo(Path.of("m2-seed-a"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/srv/temper/other", "/srv/temper/m2-seed-x", "/etc/systemd/user/default.target.wants/other.service", "/etc/sudoers.d/temper-gate",
                            "/etc/temper/ledger", "/srv/temper/m2-seed/inner"})
    void aLinkOffTheListIsRefusedAndNothingIsCreated(String link) throws Exception {
        var dir = dirs("/srv/temper");

        dirs("/etc/systemd/user/default.target.wants");
        dirs("/etc/sudoers.d");
        dirs("/etc/temper");

        var out = fx.call().run("symlink", "m2-seed-a", link);

        assertThat(out.rc()).as("<<the SYMLINKS list check refuses " + link + ">> " + out.err()).isEqualTo(REFUSE);
        assertNothingElse(dir);
        assertNothingElse(fx.root.resolve("etc/systemd/user/default.target.wants"));
        assertNothingElse(fx.root.resolve("etc/sudoers.d"));
        assertNothingElse(fx.root.resolve("etc/temper"));
    }

    @Test
    void aLinkOffTheListIsRefusedBeforeAnyWalk() throws Exception {
        var out = fx.call().run("symlink", "m2-seed-a", "/nowhere/at/all");

        assertThat(out.rc()).as("<<the list check comes before the walk: REFUSE, not FAIL>> " + out.err()).isEqualTo(REFUSE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"a/b", "../m2-seed", "..", ".", "/etc/shadow", "/srv/temper/x", "", "x/", "a/../b"})
    void aSeedTargetThatIsNotAPlainNameIsRefusedAndNothingIsCreated(String target) throws Exception {
        var dir = dirs("/srv/temper");
        var out = fx.call().run("symlink", target, SEED);

        assertThat(out.rc()).as("<<the target check refuses '" + target + "'>> " + out.err()).isEqualTo(REFUSE);
        assertNothingElse(dir);
    }

    @ParameterizedTest
    @ValueSource(strings = {"temper-docker.service", "../../temper-docker.service", "../other.service", "/etc/systemd/user/temper-docker.service", "../temper-docker.service/",
                            ".."})
    void aWantsTargetOtherThanTheOneUnitIsRefusedAndNothingIsCreated(String target) throws Exception {
        var dir = dirs("/etc/systemd/user/default.target.wants");
        var out = fx.call().run("symlink", target, WANTS);

        assertThat(out.rc()).as("<<the W4 target is exactly ../temper-docker.service, not '" + target + "'>> " + out.err()).isEqualTo(REFUSE);
        assertNothingElse(dir);
    }

    @Test
    void aRegularFileAtTheLinkIsRefusedAndKept() throws Exception {
        dirs("/srv/temper");

        var file = fx.file(SEED, "KEEP\n");
        var out = fx.call().run("symlink", "m2-seed-a", SEED);

        assertThat(out.rc()).as("<<a foreign file is never replaced>> " + out.err()).isEqualTo(REFUSE);
        assertThat(file).hasContent("KEEP\n");
        assertThat(file).isRegularFile();
    }

    @Test
    void aDirectoryAtTheLinkIsRefusedAndKept() throws Exception {
        var dir = dirs("/srv/temper");

        RootIoFixture.dir(dir.resolve("m2-seed"), "rwxr-xr-x");

        var out = fx.call().run("symlink", "m2-seed-a", SEED);

        assertThat(out.rc()).as("<<a directory is never replaced>> " + out.err()).isEqualTo(REFUSE);
        assertThat(dir.resolve("m2-seed")).isDirectory();
    }

    @Test
    void aSymlinkedDirectoryOnTheWayIsRefusedAndNothingIsWrittenBehindIt() throws Exception {
        var behind = fx.decoy.resolve("temper");

        Files.createDirectories(behind);
        dirs("/srv");
        Files.createSymbolicLink(fx.root.resolve("srv/temper"), behind);

        var out = fx.call().run("symlink", "m2-seed-a", SEED);

        assertThat(out.rc()).as("<<the trust walk never follows a link>> " + out.err()).isEqualTo(REFUSE);
        assertNothingElse(behind);
    }

    @Test
    void aGroupWritableDirectoryOfTheLinkIsRefusedAndNothingIsCreated() throws Exception {
        var dir = dirs("/srv/temper");

        RootIoFixture.mode(dir, "rwxrwxr-x");

        var out = fx.call().run("symlink", "m2-seed-a", SEED);

        assertThat(out.rc()).as("<<a directory temper could write is not trusted>> " + out.err()).isEqualTo(REFUSE);
        assertNothingElse(dir);
    }

    @Test
    void aMissingDirectoryOfTheLinkIsNotCreated() throws Exception {
        var out = fx.call().run("symlink", "m2-seed-a", SEED);

        assertThat(out.rc()).as("<<the verb creates no directory>> " + out.err()).isEqualTo(13);
        assertThat(fx.root.resolve("srv")).doesNotExist();
    }

    /// the list is compared on the normalized logical path (the same rule as `remove`), the walk on that path under the test root: `//` and `/./`
    /// collapse, `..` is refused, and the link lands under the root, never at the real path.
    @Test
    void theLinkThroughAnotherSpellingLandsUnderTheRootAndADotDotSpellingIsRefused() throws Exception {
        dirs("/srv/temper");
        assertThat(fx.call().run("symlink", "m2-seed-a", "/srv//temper/./m2-seed").rc()).as("<<the normalized path decides>>").isEqualTo(OK);
        assertThat(Files.readSymbolicLink(seedLink())).isEqualTo(Path.of("m2-seed-a"));
        assertThat(Path.of("/srv/temper/m2-seed")).as("<<nothing is made at the real path>>").doesNotExist();
        assertThat(fx.call().run("symlink", "m2-seed-b", "/srv/x/../temper/m2-seed").rc()).as("<<a '..' spelling is refused>>").isEqualTo(REFUSE);
        assertThat(Files.readSymbolicLink(seedLink())).isEqualTo(Path.of("m2-seed-a"));
    }

    @Test
    void theArgumentCountIsChecked() throws Exception {
        assertThat(fx.call().run("symlink").rc()).isEqualTo(USAGE);
        assertThat(fx.call().run("symlink", "a").rc()).isEqualTo(USAGE);
        assertThat(fx.call().run("symlink", "a", SEED, "c").rc()).isEqualTo(USAGE);
    }

    @Test
    void theLinkIsAChangeSoAStopAfterItIsFailNotRefuse() throws Exception {
        dirs("/srv/temper");

        var out = fx.call().termAfter(1).run("symlink", "m2-seed-a", SEED);

        assertThat(out.rc()).as("<<a stop after the first change is FAIL, never REFUSE>> " + out.err()).isEqualTo(13);
        assertThat(out.err()).contains("may have changed");
    }
}
