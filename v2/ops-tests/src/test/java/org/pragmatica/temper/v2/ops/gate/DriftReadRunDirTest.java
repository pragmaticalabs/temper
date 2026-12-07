package org.pragmatica.temper.v2.ops.gate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;


/// A10 (B4 F3: the failure-input tests deleted with the dropped v1 reader, 2b4ac4222, come back for `drift-read`): the root-only
/// file under `/run/temper` that holds the names a run does not print is written only into a directory of root's that no one else may
/// write, through a temporary file and a rename; a publish that fails refuses the run (83) and prints nothing. The arm that needs the
/// file is D5's: a setuid file in a directory only root may see.
class DriftReadRunDirTest {
    private DriftFixture box;

    @BeforeEach
    void aHostWithAHiddenSetuidFile() throws Exception {
        box = DriftFixture.create();
        assertThat(Files.getAttribute(box.base, "unix:uid")).as("the test user must not be root").isNotEqualTo(0);
        box.takeBaseline();
        box.mutate(() -> {
            box.put("opt/hidden/su", "x");
            box.chmod("4755", "opt/hidden/su");
        });
    }

    @AfterEach
    void removeTheHost() throws Exception {
        box.close();
    }

    private static void refused83(GateScripts.Out out, String why) {
        assertThat(out.rc()).as("rc of\n%s%s", out.out(), out.err()).isEqualTo(83);
        assertThat(out.out()).as("a refused run prints nothing").isEmpty();
        assertThat(out.err()).contains("refused").contains(why);
    }

    @Test
    void control_aRunTemperOfRoots_receivesTheRootOnlyFile_0600() throws Exception {
        var out = box.compare();

        assertThat(out.rc()).as(out.out() + out.err()).isEqualTo(82);
        assertThat(out.out()).contains("root-only file /run/temper/drift-read.D5");
        assertThat(Files.getPosixFilePermissions(box.rootOnly("D5"))).containsExactlyInAnyOrder(PosixFilePermission.OWNER_READ,
                                                                                                PosixFilePermission.OWNER_WRITE);
    }

    @Test
    void aRunTemperThatIsARegularFile_isRefused83() throws Exception {
        box.mutate(() -> {
            Files.delete(box.root.resolve("run/temper/.keep"));
            Files.delete(box.root.resolve("run/temper"));
            Files.writeString(box.root.resolve("run/temper"), "not a directory");
        });

        refused83(box.compare(), "/run/temper");
    }

    @ParameterizedTest
    @ValueSource(strings = {"777", "775", "757", "722"})
    void aRunTemperThatOthersCanWrite_isRefused83(String mode) throws Exception {
        box.chmod(mode, "run/temper");

        refused83(box.compare(), "/run/temper");
        assertThat(Files.exists(box.rootOnly("D5"))).as("nothing is published into it").isFalse();
    }

    @Test
    void aRunTemperThatIsALink_isRefused83() throws Exception {
        box.mutate(() -> {
            Files.createDirectories(box.root.resolve("srv/elsewhere"));
            Files.delete(box.root.resolve("run/temper/.keep"));
            Files.delete(box.root.resolve("run/temper"));
            Files.createSymbolicLink(box.root.resolve("run/temper"), Path.of("/srv/elsewhere"));
        });

        refused83(box.compare(), "/run/temper");
        assertThat(Files.exists(box.root.resolve("srv/elsewhere/drift-read.D5"))).as("nothing is published through the link").isFalse();
    }

    @Test
    void anAbsentRunTemper_isCreatedClosedToOthers_andReceivesTheFile() throws Exception {
        box.mutate(() -> {
            Files.delete(box.root.resolve("run/temper/.keep"));
            Files.delete(box.root.resolve("run/temper"));
        });
        box.chmod("755", "run");  // lock() closes the root to the test user; the script plays root and creates /run/temper in /run
        var out = box.compare();

        assertThat(out.rc()).as(out.out() + out.err()).isEqualTo(82);
        assertThat(Files.readString(box.rootOnly("D5"))).contains("new: /opt/hidden/su");
        assertThat(Files.getPosixFilePermissions(box.root.resolve("run/temper"))).doesNotContain(PosixFilePermission.GROUP_WRITE,
                                                                                                 PosixFilePermission.OTHERS_WRITE);
    }

    /// The fixture cannot make `lstat(/run/temper)` fail alone (a mode that hides it also makes D5's `find` fail, and the run ends
    /// unread before A10 is reached), so the reader answers UNREADABLE for that one path: the publish must refuse, never create.
    @Test
    void aRunTemperThatCannotBeTold_isRefused_neverTakenForAbsent() throws Exception {
        var harness = Files.createTempFile("harness", ".py");
        var root = Files.createTempDirectory("rootless");

        try {
            Files.writeString(harness, """
                    import importlib.machinery, importlib.util, os, sys
                    sys.dont_write_bytecode = True
                    loader = importlib.machinery.SourceFileLoader("drift_read", sys.argv[1])
                    m = importlib.util.module_from_spec(importlib.util.spec_from_loader("drift_read", loader))
                    loader.exec_module(m)
                    real = m.host_read
                    def planted(path, kind="file"):
                        if path == m.RUN_DIR and kind == "lstat":
                            return m.Got(m.UNREADABLE, None, None, "Input/output error")
                        return real(path, kind)
                    m.host_read = planted
                    m.ROOT = sys.argv[2]
                    try:
                        m.root_only_file("D5", ["new: /opt/hidden/su"])
                        print("published")
                    except m.Refused as e:
                        print("refused: %s" % e)
                    print("created" if os.path.exists(sys.argv[2] + m.RUN_DIR) else "not created")
                    """);
            var out = GateScripts.run(List.of("/usr/bin/python3", "-I", harness.toString(), GateScripts.DRIFT_READ.toString(), root.toString()),
                                      Map.of());

            assertThat(out.rc()).as(out.err()).isZero();
            assertThat(out.out().lines().toList()).hasSize(2);
            assertThat(out.out().lines().toList().get(0)).startsWith("refused: ").contains("/run/temper");
            assertThat(out.out().lines().toList().get(1)).isEqualTo("not created");
        } finally {
            Files.deleteIfExists(harness);
            Files.deleteIfExists(root);
        }
    }

    @Test
    void aPublishTargetThatIsANonEmptyDirectory_isRefused83() throws Exception {
        box.mutate(() -> box.put("run/temper/drift-read.D5/inside", "x"));

        var out = box.compare();

        assertThat(out.rc()).as(out.out() + out.err()).isEqualTo(83);
        assertThat(out.out()).isEmpty();
        assertThat(out.err()).contains("refused");
    }
}
