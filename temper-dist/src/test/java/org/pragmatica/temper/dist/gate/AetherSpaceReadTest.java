package org.pragmatica.temper.dist.gate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// `ops/v2/gate/lib/controller-hosts` (design §13.4.7 / row `controller-hosts-read`, C-G3), unit arms in a fake root: it prints
/// each `[[hosts]]` block's name and `retireAt` (or `-`), or `absent`, and nothing else the file holds; it writes the same lines,
/// the file's md5 and the read time to `/run/temper/controller-hosts`; it takes no argument; links in `aether`'s writable space
/// redirect nothing. The host arm (as the real uid `temper`, a direct open of the file exits 83 on EACCES, and the row exits 0)
/// is `AetherSpaceReadTest`'s S0/S3A/S8 step on a host, not this class.
class AetherSpaceReadTest {
    private static final String TOML = """
            [server]
            port = 7070
            token = "SECRET-TOKEN-VALUE"

            [db]
            name = "controllerdb"
            password = "SECRET-DB-PASSWORD"

            [[hosts]]
            name = "bigboy"   # name = "decoy"
            address = "localhost"
            user = "builder"
            key = "~/.ssh/SECRET-KEY-PATH"

            [[hosts]]
            name = "cloudbb-3"
            retireAt = "2026-11-13T00:00:00Z"
            tags = ["name = \\"decoy2\\""]
            """;

    private static final Pattern PRINTABLE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]* (-|\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d(\\.\\d+)?(Z|[+-]\\d\\d:\\d\\d))|absent");

    private Path root;
    private Path toml;

    @BeforeEach
    void aHostWithAetherSpace() throws Exception {
        root = Files.createTempDirectory("aether-space");
        toml = root.resolve("home/aether/.config/temper/controller.toml");
        Files.createDirectories(toml.getParent());
        Files.createDirectories(root.resolve("etc"));
        Files.writeString(root.resolve(".fake-root"), "");
        Files.writeString(root.resolve("etc/passwd"),
                          "aether:x:%s:%s::/home/aether:/bin/sh\n".formatted(Files.getAttribute(root, "unix:uid"),
                                                                             Files.getAttribute(root, "unix:gid")));
        Files.writeString(root.resolve("etc/shadow"), "root:SECRET-SHADOW-HASH:19000::::::\n");
    }

    @AfterEach
    void removeTheHost() throws IOException {
        try (Stream<Path> all = Files.walk(root)) {
            for (var p : all.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    @Test
    void theBlockNamesAndTheirRetireAt_arePrinted_andNothingElseTheFileHolds() throws Exception {
        Files.writeString(toml, TOML);
        var out = run();

        assertThat(out.rc()).isZero();
        assertThat(out.out()).isEqualTo("bigboy -\ncloudbb-3 2026-11-13T00:00:00Z\n");
        assertThat(out.out() + out.err()).doesNotContain("SECRET",
                                                         "controllerdb",
                                                         "decoy",
                                                         "localhost",
                                                         "builder",
                                                         "7070");
        assertThat(out.out().lines()).allMatch(l -> PRINTABLE.matcher(l).matches());
    }

    @Test
    void aMissingFile_printsAbsent_aMissingHomeToo() throws Exception {
        Files.deleteIfExists(toml);
        assertThat(run().out()).isEqualTo("absent\n");
        Files.delete(toml.getParent());
        Files.delete(toml.getParent().getParent());
        Files.delete(toml.getParent().getParent().getParent());
        assertThat(run().out()).isEqualTo("absent\n");
        assertThat(run().rc()).isZero();
    }

    @Test
    void theRootOwnedCopy_holdsTheSameLines_theFilesMd5_andTheReadTime_writtenThroughATemporaryFile() throws Exception {
        Files.writeString(toml, TOML);
        run();
        var copy = root.resolve("run/temper/controller-hosts");
        var lines = Files.readAllLines(copy);

        assertThat(lines).hasSize(4);
        assertThat(lines.subList(0, 2)).containsExactly("bigboy -", "cloudbb-3 2026-11-13T00:00:00Z");
        assertThat(lines.get(2)).isEqualTo("md5 " + HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(TOML.getBytes())));
        assertThat(lines.get(3)).matches("read \\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\dZ");
        assertThat(Files.getPosixFilePermissions(copy)).isEqualTo(PosixFilePermissions.fromString("rw-r--r--"));
        try (Stream<Path> dir = Files.list(copy.getParent())) {
            assertThat(dir.map(p -> p.getFileName()
                                     .toString())).containsExactly("controller-hosts");
        }
    }

    @Test
    void anAbsentFile_isWrittenToTheRootOwnedCopyToo() throws Exception {
        Files.deleteIfExists(toml);
        run();
        assertThat(Files.readAllLines(root.resolve("run/temper/controller-hosts")).subList(0, 2)).containsExactly("absent",
                                                                                                                  "md5 -");
    }

    @Test
    void aPathArgument_isRefused_andPrintsNoLineOfThePath() throws Exception {
        Files.writeString(toml, TOML);
        for (var arg : List.of(root.resolve("etc/shadow").toString(),
                               "/etc/shadow",
                               "x")) {
            var out = GateScripts.run(List.of(GateScripts.CONTROLLER_HOSTS.toString(), arg),
                                      env());

            assertThat(out.rc()).isEqualTo(83);
            assertThat(out.out()).isEmpty();
            assertThat(out.out() + out.err()).doesNotContain("SECRET");
        }

        assertThat(root.resolve("run")).doesNotExist();
    }

    @Test
    void aSymlinkedFile_isRefused() throws Exception {
        Files.deleteIfExists(toml);
        Files.createSymbolicLink(toml, root.resolve("etc/shadow"));
        assertRefused(run());
    }

    @Test
    void aSymlinkedDirectoryInAethersSpace_redirectsNothing() throws Exception {
        Files.createDirectories(root.resolve("elsewhere"));
        Files.writeString(root.resolve("elsewhere/controller.toml"), TOML);
        Files.deleteIfExists(toml);
        Files.delete(toml.getParent());
        Files.createSymbolicLink(toml.getParent(), root.resolve("elsewhere"));
        assertRefused(run());
    }

    @Test
    void aFileThatIsNotAethers_orNotRegular_orOver1MiB_isRefused() throws Exception {
        Files.writeString(toml, TOML);
        Files.writeString(root.resolve("etc/passwd"),
                          "aether:x:%d:1::/home/aether:/bin/sh\n".formatted(((Integer) Files.getAttribute(root,
                                                                                                          "unix:uid")) + 1));
        assertRefused(run());
        Files.writeString(root.resolve("etc/passwd"),
                          "aether:x:%s:1::/home/aether:/bin/sh\n".formatted(Files.getAttribute(root, "unix:uid")));
        Files.writeString(toml, TOML + "# " + "x".repeat(1 << 20) + "\n");
        assertRefused(run());
        Files.delete(toml);
        Files.createDirectory(toml);
        assertRefused(run());
    }

    @Test
    void aValueThatIsNotTheShapeOfANameOrAnInstant_isRefused_neverPrinted() throws Exception {
        for (var block : List.of("name = \"SECRET value with spaces\"",
                                 "name = \"ok\"\nretireAt = \"SECRET\"",
                                 "name = 7070",
                                 "address = \"SECRET\"",
                                 "name = \"\"",
                                 "name = \"a\\nb\"",
                                 "name = \"\"\"multi\nline\"\"\"")) {
            Files.writeString(toml, "[[hosts]]\n" + block + "\n");
            var out = run();

            assertThat(out.rc()).as(block).isEqualTo(83);
            assertThat(out.out()).as(block).isEmpty();
            assertThat(out.err()).as(block).doesNotContain("SECRET");
        }
    }

    @Test
    void aTableThatIsNotTheHostsArray_isNotAHostBlock() throws Exception {
        Files.writeString(toml,
                          "[[hosts]]\nname = \"real\"\n[[servers]]\nname = \"decoy-array\"\n[hosts]\nname = \"decoy-table\"\n");
        var out = run();

        assertThat(out.rc()).isZero();
        assertThat(out.out()).isEqualTo("real -\n");
    }

    @Test
    void aMultiLineStringHoldingAFakeHostsHeader_isRefused_notParsed() throws Exception {
        Files.writeString(toml, "[[hosts]]\nname = \"real\"\nnote = \"\"\"\n[[hosts]]\nname = \"decoy\"\n\"\"\"\n");
        var out = run();

        assertThat(out.rc()).isEqualTo(83);
        assertThat(out.out()).isEmpty();
        assertThat(out.err()).doesNotContain("decoy");
    }

    @Test
    void aMarkerlessFakeRoot_isRefused() throws Exception {
        Files.writeString(toml, TOML);
        Files.delete(root.resolve(".fake-root"));
        assertRefused(run());
    }

    @Test
    void aFileWithNoHostsBlock_printsNothingButSucceeds_noBlockIsNotAbsent() throws Exception {
        Files.writeString(toml, "[server]\nport = 7070\n");
        var out = run();

        assertThat(out.rc()).isZero();
        assertThat(out.out()).isEmpty();
    }

    // ---- G4 fix round 1, A10: a publish that fails is refused (83), and /run/temper is checked before use ---------------------
    @Test
    void aRunTemperThatIsARegularFile_isRefused83() throws Exception {
        Files.writeString(toml, TOML);
        Files.createDirectories(root.resolve("run"));
        Files.writeString(root.resolve("run/temper"), "not a directory");
        assertRefused(run());
    }

    @Test
    void aRunTemperAnyoneCanWrite_isRefused83() throws Exception {
        Files.writeString(toml, TOML);
        Files.createDirectories(root.resolve("run/temper"));
        new ProcessBuilder("/bin/chmod", "777", root.resolve("run/temper").toString()).start().waitFor();
        assertRefused(run());
    }

    @Test
    void aPublishTargetThatIsANonEmptyDirectory_isRefused83() throws Exception {
        Files.writeString(toml, TOML);
        Files.createDirectories(root.resolve("run/temper/controller-hosts/inside"));
        assertRefused(run());
    }

    private GateScripts.Out run() throws Exception {
        return GateScripts.run(List.of(GateScripts.CONTROLLER_HOSTS.toString()),
                               env());
    }

    private Map<String, String> env() {
        return Map.of("CONTROLLER_HOSTS_ROOT", root.toString());
    }

    private static void assertRefused(GateScripts.Out out) {
        assertThat(out.rc()).isEqualTo(83);
        assertThat(out.out()).isEmpty();
        assertThat(out.err()).contains("refused");
    }
}
