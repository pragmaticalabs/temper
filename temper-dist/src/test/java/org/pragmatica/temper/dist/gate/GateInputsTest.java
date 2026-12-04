package org.pragmatica.temper.dist.gate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Arrays;
import java.util.Comparator;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.pragmatica.temper.testsupport.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;


/// The check form's sources and rows (design 13.4.4, steps 2, 3 and 4's row-level part; C-G2, R11-4): the installed copies
/// against the ledger's last line, the open-fd checks, an absent row, a row with no gate act. The fixture's `ownedByRoot`
/// stands for root:root (a test cannot chown): the gate is told which owner to expect.
///
/// Mutations: `--check` exits 0 always ([#anInputRewrittenWithNoLedgerLine_is83]); the md5 compare skipped, the first ledger line
/// read ([#aReinstallAppendsALine_andOnlyTheLastGoverns]); a vanished input read as empty ([#aHostBeforeItsFirstAct_is83_neverZero]);
/// `O_NOFOLLOW` or `fstat` dropped ([#anInputThatIsASymlink_is86], [#anInputNotOwnedByRoot_is86], [#aWritableInput_is86]).
class GateInputsTest {
    static final String[] INPUTS = {"host-gates.rows", "standing", "hosts.map", "terms", "ledger"};

    @TempDir
    Path dir;

    GateFixture host;

    @BeforeEach
    void installedQuietHost() throws Exception {
        host = new GateFixture(dir).process(1, 0, 0, "/init.scope", "systemd", 5000).installed();
    }

    @Test
    void anInstalledHost_passes() throws Exception {
        assertThat(host.run("--check", "reboot").rc()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"host-gates.rows", "standing", "hosts.map", "terms"})
    void anInputRewrittenWithNoLedgerLine_is83(String input) throws Exception {
        var file = dir.resolve("etc/temper/" + input);

        Files.writeString(file,
                          Files.readString(file) + (input.equals("host-gates.rows")
                                                    ? "# a root cp\n"
                                                    : "container " + GateFixture.CID + "\n"));
        var result = host.run("--check", "reboot");

        assertThat(result.rc()).as("a root write that is not an install act").isEqualTo(83);
        assertThat(result.err()).contains(input + " differs from the ledger's last line");
    }

    @Test
    void aReinstallAppendsALine_andOnlyTheLastGoverns() throws Exception {
        host.standing("container %s temper-pg\n".formatted(GateFixture.CID));
        assertThat(host.run("--check", "reboot").rc()).as("rewritten, not yet installed").isEqualTo(83);
        host.install("seed-host-apply");
        assertThat(host.run("--check", "reboot").rc()).as("the install act appended its line").isZero();
        assertThat(Files.readAllLines(dir.resolve("etc/temper/ledger"))).hasSize(2);
    }

    @Test
    void aHostBeforeItsFirstAct_is83_neverZero() throws Exception {
        Files.delete(dir.resolve("etc/temper/ledger"));
        assertThat(host.run("--check", "reboot").rc()).as("no ledger").isEqualTo(83);
        Files.delete(dir.resolve("etc/temper/standing"));
        assertThat(host.run("--check", "reboot").rc()).as("no standing").isEqualTo(83);
        for (var name : INPUTS) Files.deleteIfExists(dir.resolve("etc/temper/" + name));

        Files.delete(dir.resolve("etc/temper"));
        var result = host.run("--check", "reboot");

        assertThat(result.rc()).as("no /etc/temper at all").isEqualTo(83);
        assertThat(result.err()).startsWith("temper-gate: refuse 83 ");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "2026-12-04T00:00:00Z first-act a b c d rev0\n", "2026-12-04T00:00:00Z first-act a b c rev0 sha0\n", "garbage\n\n"})
    void aLedgerWithoutAWellFormedLastLine_is83(String content) throws Exception {
        Files.writeString(dir.resolve("etc/temper/ledger"), content);
        assertThat(host.run("--check", "reboot").rc()).isEqualTo(83);
    }

    @ParameterizedTest
    @CsvSource({"nine-fields", "seven-fields", "uppercase-md5", "double-space", "short-sha", "uppercase-sha", "tab-separator", "two-word-act",
                "leading-space", "trailing-space", "bad-utc", "utc-no-zone", "utc-offset", "utc-word"})
    void aLedgerLastLineThatIsNotExactlyTheEightFieldForm_is83(String defect) throws Exception {
        var file = dir.resolve("etc/temper/ledger");
        var good = Files.readString(file).stripTrailing();
        var f = good.split(" ");
        var line = switch (defect) {
            case "nine-fields" -> good + " extra";
            case "seven-fields" -> String.join(" ", f[0], f[1], f[2], f[3], f[4], f[6], f[7]);
            case "uppercase-md5" -> good.replace(f[2], f[2].toUpperCase().replace('X', 'A'));
            case "double-space" -> good.replace(f[1] + " ", f[1] + "  ");
            case "short-sha" -> good.substring(0, good.length() - 1);
            case "uppercase-sha" -> good.substring(0, good.length() - 1) + "A";
            case "tab-separator" -> good.replace(f[1] + " ", f[1] + "\t");
            case "two-word-act" -> good.replace(f[1], "seed host");
            case "leading-space" -> " " + good;
            case "trailing-space" -> good + " ";
            case "utc-no-zone" -> good.replace(f[0], "2026-12-04T00:00:00");
            case "utc-offset" -> good.replace(f[0], "2026-12-04T00:00:00+01:00");
            case "utc-word" -> good.replace(f[0], "yesterday");
            default -> good.replace(f[0], "2026-12-04 00:00:00");
        };
        Files.writeString(file, line + "\n");
        assertThat(f).as("the fixture's own line is eight fields").hasSize(8);
        assertThat(f[2]).as("the md5 has a letter to upper-case").matches(".*[a-f].*");
        var result = host.run("--check", "reboot");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("ledger has no well-formed last line");
    }

    /// One mutation per gap: a ledger field separator that is anything but one space (a longer run, or a tab) is 83, in each of
    /// the seven gaps (the md5 gaps, the rev gap and the sha gap are separate positions of the one pattern).
    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3, 4, 5, 6})
    void aLedgerGapThatIsNotOneSpace_is83_inEachGap(int gap) throws Exception {
        var file = dir.resolve("etc/temper/ledger");
        var f = Files.readString(file).stripTrailing().split(" ");

        for (var separator : new String[]{"  ", "\t", "\u00a0"}) {
            var line = String.join(" ", Arrays.copyOfRange(f, 0, gap + 1)) + separator
                       + String.join(" ", Arrays.copyOfRange(f, gap + 1, f.length));
            Files.writeString(file, line + "\n");
            var result = host.run("--check", "reboot");

            assertThat(result.rc()).as("gap %d, separator %s".formatted(gap, separator.codePoints().boxed().toList())).isEqualTo(83);
        }
    }

    @Test
    void anInputNotOwnedByRoot_is86() throws Exception {
        host.ownedByRoot = false;
        var result = host.run("--check", "reboot");

        assertThat(result.rc()).as("the files are temper's, the gate expects root:root").isEqualTo(86);
        assertThat(result.err()).contains("not owned by root:root");
    }

    @ParameterizedTest
    @ValueSource(strings = {"rw-rw-r--", "rw-r--rw-", "rw-rw-rw-"})
    void aWritableInput_is86(String mode) throws Exception {
        for (var input : INPUTS) {
            var file = dir.resolve("etc/temper/" + input);

            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString(mode));
            assertThat(host.run("--check", "reboot").rc()).as("%s %s", input, mode).isEqualTo(86);
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
        }

        assertThat(host.run("--check", "reboot").rc()).as("restored").isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"host-gates.rows", "standing", "hosts.map", "terms", "ledger"})
    void anInputThatIsASymlink_is86(String input) throws Exception {
        var file = dir.resolve("etc/temper/" + input);
        var copy = Files.copy(file, dir.resolve("copy-of-" + input));

        Files.delete(file);
        Files.createSymbolicLink(file, copy);
        var result = host.run("--check", "reboot");

        assertThat(result.rc()).as("a symlink to a regular file with the right bytes").isEqualTo(86);
        assertThat(result.err()).contains(input + " is a symlink");
    }

    @ParameterizedTest
    @CsvSource({"host-gates.rows,directory", "standing,directory", "hosts.map,directory", "terms,directory", "ledger,directory",
                "host-gates.rows,fifo", "standing,fifo", "hosts.map,fifo", "terms,fifo", "ledger,fifo"})
    void anInputThatIsNotARegularFile_is86(String input, String kind) throws Exception {
        var file = dir.resolve("etc/temper/" + input);

        Files.delete(file);
        if (kind.equals("directory")) {
            Files.createDirectory(file);
            // the host's umask may be 002: a group-writable directory would be refused 86 for the wrong reason
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
        } else {
            HermeticProcess.builder("mkfifo", "-m", "644", file.toString()).inheritIO().start().waitFor();
        }
        var result = host.run("--check", "reboot");

        assertThat(result.rc()).as("%s as a %s: the gate neither blocks on it nor reads it", input, kind).isEqualTo(86);
        assertThat(result.err()).contains(input + " is not a regular file");
    }

    @ParameterizedTest
    @ValueSource(strings = {"host-gates.rows", "standing", "hosts.map", "terms", "ledger"})
    void anAbsentInput_is83_andSaysAbsent(String input) throws Exception {
        Files.delete(dir.resolve("etc/temper/" + input));
        var result = host.run("--check", "reboot");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains(input + " absent");
    }

    @ParameterizedTest
    @ValueSource(strings = {"host-gates.rows", "standing", "hosts.map", "terms", "ledger"})
    void anUnreadableInput_is83_andSaysUnreadable(String input) throws Exception {
        var file = dir.resolve("etc/temper/" + input);

        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("---------"));
        assumeFalse(Files.isReadable(file), "running as root: mode 000 is still readable");
        var result = host.run("--check", "reboot");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("refuse 83 " + input + " unreadable");
    }

    @Test
    void anAbsentRow_is80() throws Exception {
        var result = host.run("--check", "no-such-row");

        assertThat(result.rc()).isEqualTo(80);
        assertThat(result.err()).isEqualTo("temper-gate: refuse 80 no row no-such-row\n");
    }

    @Test
    void aRowWithNoGateAct_is87_neverLentRoot() throws Exception {
        var result = host.run("--check", "C1");

        assertThat(result.rc()).isEqualTo(87);
        assertThat(result.err()).contains("row C1 has no gate act");
    }

    @Test
    void aRowWithNoCheckFormCondition_is83_neverZero() throws Exception {
        var result = host.run("--check", "seed-host");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("row seed-host has no check-form condition");
    }

    @Test
    void aReadRow_hasNothingToRefuse() throws Exception {
        assertThat(host.run("--check", "drift-read").rc()).isZero();
    }

    @Test
    void aMalformedStanding_is83_neverAnEmptySet() throws Exception {
        host.standing("container not-a-container-id\n").install("seed-host-apply");
        assertThat(host.run("--check", "reboot").rc()).isEqualTo(83);
    }

    @Test
    void anUnreadableCgroupTree_is83_neverEmpty() throws Exception {
        try (var tree = Files.walk(dir.resolve("sys/fs/cgroup"))) {
            tree.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile()
                                                                 .delete());
        }

        assertThat(host.run("--check", "reboot").rc()).isEqualTo(83);
    }

    @Test
    void anUnreadableProcessList_is83_neverEmpty() throws Exception {
        var procs = dir.resolve("sys/fs/cgroup/cgroup.procs");

        Files.setPosixFilePermissions(procs, PosixFilePermissions.fromString("---------"));
        assumeFalse(Files.isReadable(procs), "running as root: mode 000 is still readable");
        assertThat(host.run("--check", "reboot").rc()).isEqualTo(83);
    }
}
