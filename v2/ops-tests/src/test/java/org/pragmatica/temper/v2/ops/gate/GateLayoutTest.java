package org.pragmatica.temper.v2.ops.gate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Comparator;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;


/// B2, C-V2-LAYOUT: the installed layout mirrors the repo's `ops/v2` under ONE prefix (`/usr/local/lib/temper-v2`): the gate at
/// `<prefix>/gate/temper-gate`, its lib at `<prefix>/gate/lib` (the one directory drift-read also reads `ledger_form.py` from). Failure input: a gate installed outside the
/// prefix, or a missing `gate/lib` -> 83, never a fallback to PATH. The harness sets the fixture's prefix (`<root>/opt/gate-tree`) as an Env
/// attribute; the installed file's own `Env()` has the real one.
///
/// Mutations: no prefix check; the check against a prefix other than the Env's; the lib read from beside the gate; a lib directory
/// that is not `<prefix>/gate/lib`; a prefix check only in one form (GateActTest holds the act form's).
class GateLayoutTest {
    @TempDir
    Path dir;

    GateFixture host;

    Path prefix;

    @BeforeEach
    void installedQuietHost() throws Exception {
        host = new GateFixture(dir);
        host.write("etc/temper/host-gates.rows", GateFixture.ROWS).installed();
        prefix = dir.resolve("opt/gate-tree");
    }

    /// The layout of the repo under the prefix: `gate/temper-gate`, `gate/lib/ledger_form.py`; modes 0755 / 0644, nothing else.
    private Path gateInPrefix() throws IOException {
        var gate = prefix.resolve("gate").resolve("temper-gate");

        Files.createDirectories(gate.getParent());
        Files.createDirectories(prefix.resolve("gate/lib"));
        Files.copy(GateFixture.GATE, gate, StandardCopyOption.REPLACE_EXISTING);
        Files.copy(GateFixture.LEDGER_FORM, prefix.resolve("gate/lib").resolve("ledger_form.py"), StandardCopyOption.REPLACE_EXISTING);
        Files.setPosixFilePermissions(gate.getParent(), PosixFilePermissions.fromString("rwxr-xr-x"));
        Files.setPosixFilePermissions(gate, PosixFilePermissions.fromString("rwxr-xr-x"));
        Files.setPosixFilePermissions(prefix.resolve("gate/lib"), PosixFilePermissions.fromString("rwxr-xr-x"));
        Files.setPosixFilePermissions(prefix.resolve("gate/lib").resolve("ledger_form.py"), PosixFilePermissions.fromString("rw-r--r--"));
        Files.setPosixFilePermissions(prefix, PosixFilePermissions.fromString("rwxr-xr-x"));

        return gate;
    }

    @Test
    void aGateAtPrefixGateTemperGate_withItsLibAtPrefixLib_passesTheCheck() throws Exception {
        var result = host.exec(new String[] {"--check", "drift-read"}, gateInPrefix());

        assertThat(result.rc()).as(result.err()).isZero();
        assertThat(result.out()).isEqualTo("temper-gate: check drift-read ok\n");
    }

    /// The installed file itself (its own `Env()`, no seam) names the real prefix: run from the repo, it is outside it.
    @Test
    void theInstalledFileOwnEnv_namesTheRealPrefix() throws Exception {
        var result = GateFixture.runInstalled("--check", "drift-read");

        assertThat(result.rc()).as(result.err()).isEqualTo(83);
        assertThat(result.err()).isEqualTo("temper-gate: refuse 83 gate is at %s, not /usr/local/lib/temper-v2/gate/temper-gate\n".formatted(GateFixture.GATE.toRealPath()));
    }

    @Test
    void aGateInstalledOutsideThePrefix_is83_namingWhereItIs_evenWithALibBesideIt() throws Exception {
        gateInPrefix();
        var elsewhere = dir.resolve("elsewhere");

        Files.createDirectories(elsewhere.resolve("lib"));
        Files.copy(GateFixture.GATE, elsewhere.resolve("temper-gate"));
        Files.copy(GateFixture.LEDGER_FORM, elsewhere.resolve("lib").resolve("ledger_form.py"));
        var result = host.exec(new String[] {"--check", "drift-read"}, elsewhere.resolve("temper-gate"));

        assertThat(result.rc()).as(result.err()).isEqualTo(83);
        assertThat(result.err()).isEqualTo("temper-gate: refuse 83 gate is at %s, not %s\n".formatted(elsewhere.resolve("temper-gate"), prefix.resolve("gate/temper-gate")));
        assertThat(result.out()).isEmpty();
    }

    /// A symlink placed at the prefix path does not make a gate elsewhere "inside" it: the gate's own realpath is compared.
    /// The prefix the Env holds may be reached through a symlink: it is resolved like the gate's own path, so the install check passes (the same gate is "at" it)
    /// and the refusal that follows is the lib read's, which never follows a symlink (a symlink in the install chain is the install's fault, 83 naming the lib file).
    @Test
    void aPrefixReachedThroughASymlink_isTheSamePrefix_andTheLibReadRefusesTheLink() throws Exception {
        var link = dir.resolveSibling(dir.getFileName() + "-link");

        Files.createSymbolicLink(link, dir);
        try {
            assertThat(throughTheLink(link).rc()).isEqualTo(83);
        } finally {
            Files.delete(link);
        }
    }

    /// The outcome that tells "the same prefix" from "not the prefix" (C-V245-R1 item 5, by exit code, not by message): past the install check the gate reads
    /// its inputs next, so a group-writable `terms` is 86; a gate that refused at the install check (an unresolved prefix) would exit 83 before reading any.
    @Test
    void aPrefixReachedThroughASymlink_passesTheInstallCheck_soTheInputsAreReadBeforeTheLibIsRefused() throws Exception {
        var link = dir.resolveSibling(dir.getFileName() + "-link");

        Files.createSymbolicLink(link, dir);
        Files.setPosixFilePermissions(dir.resolve("etc/temper/terms"), PosixFilePermissions.fromString("rw-rw-r--"));
        try {
            assertThat(throughTheLink(link).rc()).isEqualTo(86);
        } finally {
            Files.delete(link);
        }
    }

    private GateFixture.Result throughTheLink(Path link) throws Exception {
        return GateFixture.launch(java.util.List.of("python3", "-I", GateFixture.HARNESS.toString(), host.gate().toString(), link.toString(),
                                                    link.resolve("systemctl").toString(), Integer.toString(host.selfPid), "root-as-self", "--check", "drift-read"));
    }

    @Test
    void aSymlinkAtThePrefixPath_doesNotMakeAGateElsewhereInstalled() throws Exception {
        var real = dir.resolve("elsewhere");

        Files.createDirectories(real);
        Files.copy(GateFixture.GATE, real.resolve("temper-gate"));
        Files.createDirectories(prefix.resolve("gate"));
        Files.deleteIfExists(prefix.resolve("gate").resolve("temper-gate"));
        Files.createSymbolicLink(prefix.resolve("gate").resolve("temper-gate"), real.resolve("temper-gate"));
        var result = host.exec(new String[] {"--check", "drift-read"}, prefix.resolve("gate").resolve("temper-gate"));

        assertThat(result.rc()).as(result.err()).isEqualTo(83);
        assertThat(result.err()).contains("not " + prefix.resolve("gate/temper-gate"));
    }

    @Test
    void aMissingPrefixLib_is83_namingIt_neverAFallback() throws Exception {
        var gate = gateInPrefix();

        try (var tree = Files.walk(prefix.resolve("gate/lib"))) {
            for (var path : tree.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
        }

        var result = host.exec(new String[] {"--check", "drift-read"}, gate);

        assertThat(result.rc()).as(result.err()).isEqualTo(83);
        assertThat(result.err()).startsWith("temper-gate: refuse 83 " + prefix.resolve("gate/lib/ledger_form.py") + " unreadable");
        assertThat(result.out()).isEmpty();
    }

    /// The lib is `<prefix>/gate/lib` and nowhere else: a lib at `<prefix>/lib` (where root-io lives) is not read when `<prefix>/gate/lib` has none.
    @Test
    void aLibAtThePrefixRoot_isNotTheLib() throws Exception {
        var gate = gateInPrefix();

        Files.createDirectories(prefix.resolve("lib"));
        Files.copy(GateFixture.LEDGER_FORM, prefix.resolve("lib").resolve("ledger_form.py"));
        Files.delete(prefix.resolve("gate/lib").resolve("ledger_form.py"));
        var result = host.exec(new String[] {"--check", "drift-read"}, gate);

        assertThat(result.rc()).as(result.err()).isEqualTo(83);
        assertThat(result.err()).contains(prefix.resolve("gate/lib/ledger_form.py").toString());
    }
}
