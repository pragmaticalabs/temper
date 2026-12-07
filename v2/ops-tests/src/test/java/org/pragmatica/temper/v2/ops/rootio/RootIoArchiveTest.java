package org.pragmatica.temper.v2.ops.rootio;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/// `root-io install-archive --sha256 HEX DEST` (lead interface 4; INSTALL C2): the zip on stdin is unpacked into a NEW directory `/srv/temper/controller-<40 hex>`,
/// but only when its sha256 is HEX, and only when every entry is a regular file or a directory with a plain relative name. The result is root-owned and a-w.
/// Every refusal test shows the tree unchanged: nothing is left in `/srv/temper`, not even a temporary directory. [guess] the format is zip (the only artifact,
/// temperd-terra.zip); a tar would be a second reader.
class RootIoArchiveTest {
    static final int OK = 0;
    static final int USAGE = 2;
    static final int REFUSE = 12;
    static final int FAIL = 13;
    static final String SHA40 = "0123456789abcdef0123456789abcdef01234567";
    static final String DEST = "/srv/temper/controller-" + SHA40;

    record E(String name, String content, int unixMode) {
        static E file(String name, String content) {
            return new E(name, content, 0);
        }

        static E mode(String name, String content, int unixMode) {
            return new E(name, content, unixMode);
        }

        static E dir(String name) {
            return new E(name, null, 0);
        }
    }

    @TempDir
    Path tmp;

    RootIoFixture fx;
    Path srvTemper;

    @BeforeEach
    void fixture() throws Exception {
        fx = new RootIoFixture(tmp);
        // each level on its own: createDirectories would leave `srv` at the umask (775 on a build host) and the trust walk would refuse it first
        RootIoFixture.dir(fx.root.resolve("srv"), "rwxr-xr-x");
        srvTemper = RootIoFixture.dir(fx.root.resolve("srv/temper"), "rwxr-xr-x");
    }

    @AfterEach
    void makeWritable() throws IOException {
        try (var all = Files.walk(tmp)) {
            for (var p : all.filter(Files::isDirectory).toList()) {
                if (!Files.isSymbolicLink(p)) {
                    Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rwxr-xr-x"));
                }
            }
        }
    }

    static byte[] zip(E... entries) throws IOException {
        var buffer = new ByteArrayOutputStream();

        try (var z = new ZipOutputStream(buffer)) {
            z.setLevel(0);
            for (var e : entries) {
                z.putNextEntry(new ZipEntry(e.name()));
                if (e.content() != null) {
                    z.write(e.content().getBytes(StandardCharsets.UTF_8));
                }
                z.closeEntry();
            }
        }
        var bytes = buffer.toByteArray();
        var index = 0;
        var entry = 0;

        // central directory headers: PK\1\2; made-by = Unix (3), external attributes = unixMode << 16
        for (int i = 0; i + 46 <= bytes.length; i++) {
            if (bytes[i] == 'P' && bytes[i + 1] == 'K' && bytes[i + 2] == 1 && bytes[i + 3] == 2) {
                var mode = entries[entry++].unixMode();

                if (mode != 0) {
                    bytes[i + 5] = 3;
                    var attr = mode << 16;

                    bytes[i + 38] = (byte) attr;
                    bytes[i + 39] = (byte) (attr >> 8);
                    bytes[i + 40] = (byte) (attr >> 16);
                    bytes[i + 41] = (byte) (attr >> 24);
                }
                index = i;
            }
        }
        assertThat(entry).as("<<every entry has a central header>> " + index).isEqualTo(entries.length);
        return bytes;
    }

    static String sha(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private RootIoFixture.Out install(byte[] archive, String sha, String dest) throws Exception {
        return fx.call().stdinBytes(archive).run("install-archive", "--sha256", sha, dest);
    }

    private void assertNothingInstalled() throws Exception {
        try (var list = Files.list(srvTemper)) {
            assertThat(list.map(p -> p.getFileName().toString()).toList()).as("<</srv/temper holds nothing: no controller dir, no temporary directory>>").isEmpty();
        }
    }

    private static String modeOf(Path p) throws IOException {
        return PosixFilePermissions.toString(Files.getPosixFilePermissions(p, LinkOption.NOFOLLOW_LINKS));
    }

    @Test
    void anArchiveWithTheRightShaIsUnpackedReadOnlyAndOwnedByTheTrustedUser() throws Exception {
        var archive = zip(E.dir("application/"), E.mode("bin/terra", "#!/bin/sh\n", 0100755), E.mode("lib/a.jar", "JAR", 0100644), E.file("lib/b.jar", "JAR2"),
                          E.mode("setuid", "S", 0104755), E.dir("logs/"));
        var out = install(archive, sha(archive), DEST);

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);

        var dest = fx.root.resolve("srv/temper/controller-" + SHA40);

        assertThat(dest.resolve("bin/terra")).hasContent("#!/bin/sh\n");
        assertThat(dest.resolve("lib/a.jar")).hasContent("JAR");
        assertThat(dest.resolve("lib/b.jar")).hasContent("JAR2");
        assertThat(dest.resolve("application")).isDirectory();
        assertThat(dest.resolve("logs")).as("<<an empty directory entry is kept>>").isDirectory();
        assertThat(modeOf(dest.resolve("bin/terra"))).as("<<an executable stays executable, a-w>>").isEqualTo("r-xr-xr-x");
        assertThat(modeOf(dest.resolve("lib/a.jar"))).as("<<a file is a-w>>").isEqualTo("r--r--r--");
        assertThat(modeOf(dest.resolve("setuid"))).as("<<no setuid from the archive>>").isEqualTo("r-xr-xr-x");
        assertThat(modeOf(dest)).as("<<the top directory is a-w>>").isEqualTo("r-xr-xr-x");
        assertThat(modeOf(dest.resolve("lib"))).as("<<a directory is a-w>>").isEqualTo("r-xr-xr-x");
        assertThat(Files.getAttribute(dest.resolve("lib/a.jar"), "unix:uid")).as("<<owned by the trusted user>>").isEqualTo(fx.uid);
        assertThat(Files.getAttribute(dest, "unix:uid")).isEqualTo(fx.uid);
        try (var list = Files.list(srvTemper)) {
            assertThat(list.map(p -> p.getFileName().toString()).toList()).as("<<no temporary name is left>>").containsExactly("controller-" + SHA40);
        }
    }

    private static int realMode(Path p) throws IOException {
        return (Integer) Files.getAttribute(p, "unix:mode", LinkOption.NOFOLLOW_LINKS) & 07777;
    }

    // The mode is read as the integer the kernel holds: a PosixFilePermission string has no place for setuid, setgid or sticky, so it cannot see them (v262b m25).
    @ParameterizedTest(name = "entry mode {0}")
    @ValueSource(ints = {04755, 02755, 01755, 07755, 06777, 04644, 02644, 01644})
    void noSetuidSetgidOrStickyBitIsInstalledWhateverTheEntryModeSays(int entryMode) throws Exception {
        var executable = (entryMode & 0111) != 0;
        var archive = zip(E.mode("f", "F", 0100000 | entryMode), E.mode("bare", "B", entryMode), E.mode("d/", null, 040000 | entryMode), E.file("d/inner", "I"));
        var out = install(archive, sha(archive), DEST);

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);

        var dest = fx.root.resolve("srv/temper/controller-" + SHA40);

        assertThat(realMode(dest.resolve("f"))).as("<<a file entry typed regular: only the read/exec bits, no 07000 bit>>").isEqualTo(executable ? 0555 : 0444);
        assertThat(realMode(dest.resolve("bare"))).as("<<a file entry with permission bits only>>").isEqualTo(executable ? 0555 : 0444);
        assertThat(realMode(dest.resolve("d"))).as("<<a directory entry: 0555, no setgid or sticky>>").isEqualTo(0555);
        assertThat(realMode(dest)).as("<<the top directory>>").isEqualTo(0555);
    }

    @Test
    void aWrongShaIsRefusedBeforeAnythingIsUnpacked() throws Exception {
        var archive = zip(E.file("a", "A"));
        var wrong = sha(archive).replaceFirst("^.", sha(archive).charAt(0) == '0' ? "1" : "0");
        var out = install(archive, wrong, DEST);

        assertThat(out.rc()).as("<<the sha check refuses a one-digit difference>> " + out.err()).isEqualTo(REFUSE);
        assertNothingInstalled();
    }

    @Test
    void aWrongShaIsRefusedEvenWhenTheArchiveIsNotAZip() throws Exception {
        var out = install("not a zip".getBytes(StandardCharsets.UTF_8), "0".repeat(64), DEST);

        assertThat(out.rc()).as("<<the sha check refuses>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<it is the sha that refuses, not the format>>").contains("sha256");
        assertNothingInstalled();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "abc", "ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789", "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcde",
                            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef0", "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdeg"})
    void aShaThatIsNotSixtyFourLowercaseHexDigitsIsAUsageError(String sha) throws Exception {
        var archive = zip(E.file("a", "A"));
        var out = install(archive, sha, DEST);

        assertThat(out.rc()).as("<<--sha256 is 64 lowercase hex digits: '" + sha + "'>> " + out.err()).isEqualTo(USAGE);
        assertNothingInstalled();
    }

    @Test
    void theArgumentsAreChecked() throws Exception {
        assertThat(fx.call().run("install-archive").rc()).isEqualTo(USAGE);
        assertThat(fx.call().run("install-archive", DEST).rc()).as("<<no --sha256>>").isEqualTo(USAGE);
        assertThat(fx.call().run("install-archive", "--sha256", "0".repeat(64)).rc()).as("<<no destination>>").isEqualTo(USAGE);
        assertThat(fx.call().run("install-archive", "--sha256", "0".repeat(64), DEST, "extra").rc()).as("<<two destinations>>").isEqualTo(USAGE);
        assertThat(fx.call().run("install-archive", "--sha256", "0".repeat(64), "--sha256", "0".repeat(64), DEST).rc()).as("<<--sha256 twice>>").isEqualTo(USAGE);
        assertNothingInstalled();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/srv/temper/other", "/srv/temper/controller", "/srv/temper/controller-abc", "/srv/temper/controller-0123456789ABCDEF0123456789ABCDEF01234567",
                            "/srv/temper/controller-0123456789abcdef0123456789abcdef012345678", "/srv/temper/m2-seed-0123456789abcdef0123456789abcdef01234567",
                            "/srv/other/controller-0123456789abcdef0123456789abcdef01234567", "/srv/temper/sub/controller-0123456789abcdef0123456789abcdef01234567",
                            "/srv/temper/controller-0123456789abcdef0123456789abcdef01234567/lib", "/srv/temper/controller-0123456789abcdef0123456789abcdef01234567/",
                            "/tmp/controller-0123456789abcdef0123456789abcdef01234567", "/srv/temper/../temper/controller-0123456789abcdef0123456789abcdef01234567",
                            "controller-0123456789abcdef0123456789abcdef01234567", "/srv/temper"})
    void aDestinationOffTheFixedParentOrNameIsRefusedAndNothingIsCreated(String dest) throws Exception {
        RootIoFixture.dir(fx.root.resolve("srv/other"), "rwxr-xr-x");
        RootIoFixture.dir(fx.root.resolve("tmp"), "rwxr-xr-x");
        var archive = zip(E.file("a", "A"));
        var out = install(archive, sha(archive), dest);

        assertThat(out.rc()).as("<<the destination list check refuses " + dest + ">> " + out.err()).isEqualTo(REFUSE);
        assertNothingInstalled();
        try (var list = Files.list(fx.root.resolve("srv/other"))) {
            assertThat(list.toList()).isEmpty();
        }
        try (var list = Files.list(fx.root.resolve("tmp"))) {
            assertThat(list.toList()).isEmpty();
        }
    }

    @Test
    void aDestinationOffTheListIsRefusedBeforeAnyWalk() throws Exception {
        var archive = zip(E.file("a", "A"));
        var out = install(archive, sha(archive), "/nowhere/at/all");

        assertThat(out.rc()).as("<<the list check comes before the walk: REFUSE, not FAIL>> " + out.err()).isEqualTo(REFUSE);
    }

    @Test
    void anExistingDestinationDirectoryIsRefusedAndKeptAsItWas() throws Exception {
        var existing = RootIoFixture.dir(srvTemper.resolve("controller-" + SHA40), "rwxr-xr-x");
        var keep = Files.writeString(existing.resolve("KEEP"), "KEEP\n");
        var archive = zip(E.file("a", "A"));
        var out = install(archive, sha(archive), DEST);

        assertThat(out.rc()).as("<<an existing destination is refused>> " + out.err()).isEqualTo(REFUSE);
        assertThat(keep).hasContent("KEEP\n");
        assertThat(existing.resolve("a")).doesNotExist();
        try (var list = Files.list(srvTemper)) {
            assertThat(list.map(p -> p.getFileName().toString()).toList()).containsExactly("controller-" + SHA40);
        }
    }

    @Test
    void anExistingEmptyDestinationDirectoryIsRefusedToo() throws Exception {
        var existing = RootIoFixture.dir(srvTemper.resolve("controller-" + SHA40), "rwxr-xr-x");
        var archive = zip(E.file("a", "A"));
        var out = install(archive, sha(archive), DEST);

        assertThat(out.rc()).as("<<even an empty directory is not replaced>> " + out.err()).isEqualTo(REFUSE);
        assertThat(existing.resolve("a")).doesNotExist();
    }

    @Test
    void aSymlinkAtTheDestinationIsRefusedAndNothingIsWrittenBehindIt() throws Exception {
        var behind = fx.decoy.resolve("behind");

        Files.createDirectories(behind);
        Files.createSymbolicLink(srvTemper.resolve("controller-" + SHA40), behind);

        var archive = zip(E.file("a", "A"));
        var out = install(archive, sha(archive), DEST);

        assertThat(out.rc()).as("<<a link at the destination counts as existing>> " + out.err()).isEqualTo(REFUSE);
        try (var list = Files.list(behind)) {
            assertThat(list.toList()).as("<<nothing was written behind the link>>").isEmpty();
        }
    }

    static Stream<Object[]> badArchives() throws Exception {
        var ok = E.file("lib/ok.jar", "OK");

        return Stream.of(new Object[] {"an absolute name", zip(ok, E.file("/etc/evil", "x"))}, new Object[] {"a leading ..", zip(ok, E.file("../evil", "x"))},
                         new Object[] {"a .. in the middle", zip(ok, E.file("a/../../evil", "x"))}, new Object[] {"a .. that stays inside", zip(ok, E.file("a/../b", "x"))},
                         new Object[] {"a .. directory entry", zip(ok, E.dir("../evil/"))}, new Object[] {"a . component", zip(ok, E.file("./a", "x"))},
                         new Object[] {"an empty component", zip(ok, E.file("a//b", "x"))}, new Object[] {"a backslash", zip(ok, E.file("a\\b", "x"))}, new Object[] {"a line break in a name", zip(ok, E.file("a\nb", "x"))},
                         new Object[] {"a symlink entry", zip(ok, E.mode("link", "/etc/passwd", 0120777))},
                         new Object[] {"a character device entry", zip(ok, E.mode("dev", "", 020666))}, new Object[] {"a fifo entry", zip(ok, E.mode("fifo", "", 010644))},
                         new Object[] {"a socket entry", zip(ok, E.mode("sock", "", 0140755))}, new Object[] {"a block device entry", zip(ok, E.mode("blk", "", 060660))},
                         new Object[] {"a directory entry typed as a file", zip(ok, E.mode("d/", null, 0100644))},
                         new Object[] {"a file below a file", zip(E.file("a", "A"), E.file("a/b", "B"))},
                         new Object[] {"a file and a directory of one name", zip(E.file("a", "A"), E.dir("a/"))}, new Object[] {"no entry at all", zip()});
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("badArchives")
    void anArchiveWithABadEntryIsRefusedWhole(String what, byte[] archive) throws Exception {
        var out = install(archive, sha(archive), DEST);

        assertThat(out.rc()).as("<<the entry check refuses " + what + ">> " + out.err()).isEqualTo(REFUSE);
        assertNothingInstalled();
        assertThat(fx.root.resolve("etc/evil")).doesNotExist();
        assertThat(srvTemper.resolve("evil")).doesNotExist();
    }

    @Test
    void anArchiveThatIsNotAZipIsRefusedWhenItsShaMatches() throws Exception {
        var archive = "hello, not a zip".getBytes(StandardCharsets.UTF_8);
        var out = install(archive, sha(archive), DEST);

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertNothingInstalled();
    }

    @Test
    void anArchiveWithACorruptEntryIsRefusedBeforeAnythingIsUnpacked() throws Exception {
        var archive = zip(E.file("a", "FIRST"), E.file("b", "CORRUPTME-CONTENT"));
        var marker = "CORRUPTME".getBytes(StandardCharsets.UTF_8);

        for (int i = 0; i < archive.length - marker.length; i++) {
            if (archive[i] == marker[0] && archive[i + 1] == marker[1] && archive[i + 2] == marker[2]) {
                archive[i + 3] ^= 1;
                break;
            }
        }
        var out = install(archive, sha(archive), DEST);

        assertThat(out.rc()).as("<<a failing CRC refuses, it does not leave a half tree>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause: the stored entry fails its checksum>>").contains("fails its checksum");
        assertNothingInstalled();
    }

    // zip with entries a ("FIRST") and b (a text), method deflate / bz2 / lzma, one bit flipped in b's compressed stream so that the decompressor itself raises
    // (made with python zipfile; the flipped bit was searched until the class below was raised). A sha-matching archive: only the reader can refuse it.
    static final String CORRUPT_DEFLATE = "UEsDBBQAAAAIAGuRh13nLCVlBwAAAAUAAAABAAAAYXPzDAoOAQBQSwMEFAAAAAgAa5GHXa5T1iY7AAAApQAAAAEAAABiK8lIVSAszUzOVkgqyi/PU0jLr1DIKs0tKFbIL0stUigBSuckVlUqpOSnKxgYGhmbmJqZW1iCxemnDQBQSwECFAMUAAAACABrkYdd5ywlZQcAAAAFAAAAAQAAAAAAAAAAAAAAgAEAAAAAYVBLAQIUAxQAAAAIAGuRh12uU9YmOwAAAKUAAAABAAAAAAAAAAAAAACAASYAAABiUEsFBgAAAAACAAIAXgAAAIAAAAAAAA==";
    static final String CORRUPT_BZ2 = "UEsDBC4AAAAMAGuRh13nLCVlKgAAAAUAAAABAAAAYUJaaDkxQVkmU1nYIFylAAAABgABIBwAIAAhg0GaAlxxdyRThQkNggXKUFBLAwQuAAAADABrkYddrlPWJm4AAAClAAAAAQAAAGJCWmg5MEFZJlNZhyL8ZgAAR5mAQAB/4D////AgAGor9UgDRoZANBoZCv1U2oAaAADRiGGZA3IGQ8SPGlYosLRZcXmAwacChwkcgeLGjlDxDoiFkBohmeDhDY9HiKIECwUiJE/F3JFOFCQhyL8ZgFBLAQIuAy4AAAAMAGuRh13nLCVlKgAAAAUAAAABAAAAAAAAAAAAAACAAQAAAABhUEsBAi4DLgAAAAwAa5GHXa5T1iZuAAAApQAAAAEAAAAAAAAAAAAAAIABSQAAAGJQSwUGAAAAAAIAAgBeAAAA1gAAAAAA";
    static final String CORRUPT_LZMA = "UEsDBD8AAgAOAGuRh13nLCVlGAAAAAUAAAABAAAAYQkEBQBdAACAAAAjEkaK08E925n//GZQAFBLAwQ/AAIADgBrkYddrlPWJksAAAClAAAAAQAAAGIJBAUAXAAAgAAAOhoIznbH5enWBzTD0Q6/zlXhqr3g5I+YAd2N5QdUnmUlXyc6an6000kAtnLas3TlCvaa2Q2KHzEI5Mf//7pyAABQSwECPwM/AAIADgBrkYdd5ywlZRgAAAAFAAAAAQAAAAAAAAAAAAAAgAEAAAAAYVBLAQI/Az8AAgAOAGuRh12uU9YmSwAAAKUAAAABAAAAAAAAAAAAAACAATcAAABiUEsFBgAAAAACAAIAXgAAAKEAAAAAAA==";

    static Stream<Object[]> corruptEntries() {
        return Stream.of(new Object[] {"deflate", CORRUPT_DEFLATE, "zlib.error"}, new Object[] {"bz2", CORRUPT_BZ2, "OSError"},
                         new Object[] {"lzma", CORRUPT_LZMA, "LZMAError"});
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("corruptEntries")
    void aCorruptEntryOfAnyCompressionMethodIsRefusedNamingTheDecompressorsError(String method, String base64, String errorClass) throws Exception {
        var archive = Base64.getDecoder().decode(base64);
        var out = install(archive, sha(archive), DEST);

        assertThat(out.rc()).as("<<every failure reading the archive is a refusal, not 'unexpected': " + method + ">> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause: an unreadable zip, by the " + method + " decompressor's own error>>").contains("not a readable zip").contains(errorClass);
        assertNothingInstalled();
    }

    // the caps: install-archive bounds what it unpacks into /srv/temper (the real temperd-terra.zip is 132 entries, 48,793,735 bytes; see root-io ARCHIVE_MAX_*)
    static final int MAX_ENTRIES = 1024;
    static final long MAX_BYTES = 128L << 20;

    static byte[] zipOf(int emptyFiles, long bigBytes) throws IOException {
        var buffer = new ByteArrayOutputStream();

        try (var z = new ZipOutputStream(buffer)) {
            for (int i = 0; i < emptyFiles; i++) {
                z.putNextEntry(new ZipEntry("e/" + i));
                z.closeEntry();
            }
            if (bigBytes > 0) {
                z.putNextEntry(new ZipEntry("big"));
                var zeros = new byte[1 << 20];

                for (long left = bigBytes; left > 0; left -= zeros.length) {
                    z.write(zeros, 0, (int) Math.min(zeros.length, left));
                }
                z.closeEntry();
            }
        }
        return buffer.toByteArray();
    }

    @Test
    void anArchiveThatExpandsPastTheByteCapIsRefusedAndNothingIsWritten() throws Exception {
        var archive = zipOf(0, MAX_BYTES + 1);
        var out = install(archive, sha(archive), DEST);

        assertThat(archive.length).as("<<the bomb is small on the wire>>").isLessThan(1 << 20);
        assertThat(out.rc()).as("<<past the byte cap>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause: the total uncompressed size>>").contains("unpacks to " + (MAX_BYTES + 1) + " bytes").contains("more than the " + MAX_BYTES + " install-archive accepts");
        assertNothingInstalled();
    }

    @Test
    void anArchiveOneEntryPastTheCountCapIsRefusedAndNothingIsWritten() throws Exception {
        var archive = zipOf(MAX_ENTRIES + 1, 0);
        var out = install(archive, sha(archive), DEST);

        assertThat(out.rc()).as("<<past the entry cap>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the cause: the entry count>>").contains("holds " + (MAX_ENTRIES + 1) + " entries").contains("more than the " + MAX_ENTRIES + " install-archive accepts");
        assertNothingInstalled();
    }

    @Test
    void anArchiveExactlyAtBothCapsIsInstalled() throws Exception {
        var archive = zipOf(MAX_ENTRIES - 1, MAX_BYTES);
        var out = install(archive, sha(archive), DEST);

        assertThat(out.rc()).as("<<at the caps is inside them>> " + out.err()).isEqualTo(OK);
        assertThat(Files.size(srvTemper.resolve("controller-" + SHA40 + "/big"))).isEqualTo(MAX_BYTES);
    }

    @Test
    void aMissingParentDirectoryIsAFailAndNothingIsCreated() throws Exception {
        Files.delete(srvTemper);

        var archive = zip(E.file("a", "A"));
        var out = install(archive, sha(archive), DEST);

        assertThat(out.rc()).as("<<the verb creates no parent directory>> " + out.err()).isEqualTo(FAIL);
        assertThat(srvTemper).doesNotExist();
    }

    @Test
    void aSymlinkedParentIsRefusedAndNothingIsWrittenBehindIt() throws Exception {
        var behind = fx.decoy.resolve("temper");

        Files.createDirectories(behind);
        Files.delete(srvTemper);
        Files.createSymbolicLink(srvTemper, behind);

        var archive = zip(E.file("a", "A"));
        var out = install(archive, sha(archive), DEST);

        assertThat(out.rc()).as("<<the trust walk never follows a link>> " + out.err()).isEqualTo(REFUSE);
        try (var list = Files.list(behind)) {
            assertThat(list.toList()).isEmpty();
        }
    }

    @Test
    void aGroupWritableParentIsRefusedAndNothingIsCreated() throws Exception {
        RootIoFixture.mode(srvTemper, "rwxrwxr-x");

        var archive = zip(E.file("a", "A"));
        var out = install(archive, sha(archive), DEST);

        assertThat(out.rc()).as("<<a directory temper could write is not trusted>> " + out.err()).isEqualTo(REFUSE);
        assertNothingInstalled();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void aStopBeforeTheRenameLeavesNoDestinationAndNoTemporaryDirectory(int after) throws Exception {
        var archive = zip(E.file("a", "A"), E.file("d/b", "B"));
        var out = fx.call().termAfter(after).stdinBytes(archive).run("install-archive", "--sha256", sha(archive), DEST);

        assertThat(out.rc()).as("<<a stop after a change is FAIL, never REFUSE>> " + out.err()).isEqualTo(FAIL);
        assertThat(out.err()).contains("may have changed");
        assertNothingInstalled();
    }

    @Test
    void theDestinationAppearsOnlyWhole() throws Exception {
        var archive = zip(E.file("a", "A"), E.file("d/b", "B"));

        assertThat(install(archive, sha(archive), DEST).rc()).isEqualTo(OK);
        assertThat(List.of(Files.readString(srvTemper.resolve("controller-" + SHA40 + "/a")), Files.readString(srvTemper.resolve("controller-" + SHA40 + "/d/b"))))
            .containsExactly("A", "B");
    }
}
