package org.pragmatica.temper.v2.ops.rootio;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/// C-OOMD-PLAN G2: the three drop-ins `provision/oomd-dropins` writes are on `remove`'s fixed list, each under the same refusal rules as the
/// sshd drop-in ([RootIoRemoveTest]): a regular file removed, a directory, a link at the leaf or on the way, or a group-writable file refused.
class RootIoRemoveOomdTest {
    static final int OK = 0;
    static final int ABSENT = 10;
    static final int REFUSE = 12;

    @TempDir
    Path tmp;

    RootIoFixture fx;

    @BeforeEach
    void fixture() throws Exception {
        fx = new RootIoFixture(tmp);
    }

    static Stream<String> listed() {
        return Stream.of("/etc/systemd/system/user@.service.d/10-oomd-user-service-defaults.conf",
                         "/etc/systemd/system/-.slice.d/10-oomd-root-slice-defaults.conf",
                         "/etc/systemd/system/systemd-oomd.service.d/90-oomd-dropins-started.conf");
    }

    private static String parent(String path) {
        return path.substring(0, path.lastIndexOf('/'));
    }

    private void chain(String path) throws Exception {
        var dir = "";

        for (var part : parent(path).substring(1).split("/")) {
            dir = dir + "/" + part;
            RootIoFixture.dir(fx.root.resolve(dir.substring(1)), "rwxr-xr-x");
        }
    }

    @ParameterizedTest
    @MethodSource("listed")
    void theListedFileIsRemovedAndItsSiblingStays(String path) throws Exception {
        chain(path);
        var gone = fx.file(path, "ours\n");
        var kept = fx.file(parent(path) + "/50-owner.conf", "# owner\n");
        var out = fx.call().run("remove", path);

        assertThat(out.rc()).as("<<%s is on remove's list>> %s", path, out.err()).isEqualTo(OK);
        assertThat(gone).doesNotExist();
        assertThat(kept).as("<<the sibling stays>>").hasContent("# owner\n");
    }

    @ParameterizedTest
    @MethodSource("listed")
    void aFileThatIsNotThereIsAbsent(String path) throws Exception {
        chain(path);
        var out = fx.call().run("remove", path);

        assertThat(out.rc()).as("<<absent: %s>> %s", path, out.err()).isEqualTo(ABSENT);
    }

    @ParameterizedTest
    @MethodSource("listed")
    void aDirectoryAtTheLeafIsRefusedAndKept(String path) throws Exception {
        chain(path);
        var dir = RootIoFixture.dir(fx.root.resolve(path.substring(1)), "rwxr-xr-x");
        var out = fx.call().run("remove", path);

        assertThat(out.rc()).as("<<a directory at %s is refused>> %s", path, out.err()).isEqualTo(REFUSE);
        assertThat(dir).isDirectory();
    }

    @ParameterizedTest
    @MethodSource("listed")
    void aSymlinkAtTheLeafIsRefusedAndItsTargetKept(String path) throws Exception {
        var target = fx.decoy.resolve("data");

        Files.writeString(target, "KEEP\n");
        chain(path);
        Files.createSymbolicLink(fx.root.resolve(path.substring(1)), target);
        var out = fx.call().run("remove", path);

        assertThat(out.rc()).as("<<a link at %s is refused>> %s", path, out.err()).isEqualTo(REFUSE);
        assertThat(target).hasContent("KEEP\n");
    }

    @ParameterizedTest
    @MethodSource("listed")
    void aSymlinkedDirectoryOnTheWayIsRefusedAndTheFileBehindItKept(String path) throws Exception {
        var behind = fx.decoy.resolve("unit.d");

        Files.createDirectories(behind);
        Files.writeString(behind.resolve(path.substring(path.lastIndexOf('/') + 1)), "KEEP\n");
        chain(path);
        var link = fx.root.resolve(parent(path).substring(1));

        Files.delete(link);
        Files.createSymbolicLink(link, behind);
        var out = fx.call().run("remove", path);

        assertThat(out.rc()).as("<<a linked directory on the way to %s is refused>> %s", path, out.err()).isEqualTo(REFUSE);
        assertThat(behind.resolve(path.substring(path.lastIndexOf('/') + 1))).hasContent("KEEP\n");
    }

    @ParameterizedTest
    @MethodSource("listed")
    void aGroupWritableFileIsRefusedAndKept(String path) throws Exception {
        chain(path);
        var file = fx.file(path, "x\n");

        RootIoFixture.mode(file, "rw-rw-r--");
        var out = fx.call().run("remove", path);

        assertThat(out.rc()).as("<<a file temper could write is not removed: %s>> %s", path, out.err()).isEqualTo(REFUSE);
        assertThat(file).exists();
    }

    @ParameterizedTest
    @MethodSource("listed")
    void aOtherFileInTheSameDirectoryIsRefusedAndKept(String path) throws Exception {
        chain(path);
        var other = fx.file(parent(path) + "/50-owner.conf", "# owner\n");
        var out = fx.call().run("remove", parent(path) + "/50-owner.conf");

        assertThat(out.rc()).as("<<only the listed name is removable in %s>> %s", parent(path), out.err()).isEqualTo(REFUSE);
        assertThat(other).hasContent("# owner\n");
    }

    @ParameterizedTest
    @MethodSource("listed")
    void aDotDotSpellingIsRefused(String path) throws Exception {
        chain(path);
        var file = fx.file(path, "ours\n");
        var out = fx.call().run("remove", parent(path) + "/x/../" + path.substring(path.lastIndexOf('/') + 1));

        assertThat(out.rc()).as("<<a '..' spelling of %s is refused>> %s", path, out.err()).isEqualTo(REFUSE);
        assertThat(file).exists();
    }
}
