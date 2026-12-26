package org.pragmatica.temper.v2.ops.gate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Arrays;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.pragmatica.temper.v2.ops.HermeticProcess;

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
    static final String[] INPUTS = {"host-gates.rows", "terms", "ledger"};

    @TempDir
    Path dir;

    GateFixture host;

    @BeforeEach
    void installedQuietHost() throws Exception {
        host = new GateFixture(dir).installed();
    }

    @Test
    void anInstalledHost_passes() throws Exception {
        assertThat(host.run("--check", "reboot").rc()).isZero();
    }

    // ---- C-SWITCH-R10c1: field 3 is ledger_form.rows_digest, the rows' md5 with /etc/temper/exceptions folded in when it holds bytes ---------------

    static final String TWO_ROWS = "syslog group adm 4\ngeo group adm 4\n";

    @Test
    void aHostWithExceptions_whoseLastLineFoldsThem_passes() throws Exception {
        host.write("etc/temper/exceptions", TWO_ROWS).install("provision");

        var result = host.run("--check", "reboot");

        assertThat(result.rc()).as("the line describes the rows and the exceptions: %s", result.err()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"a row added", "a row removed", "the file emptied", "the file removed"})
    void anExceptionsFileChangedAfterTheAct_is83(String change) throws Exception {
        host.write("etc/temper/exceptions", TWO_ROWS).install("provision");
        switch (change) {
            case "a row added" -> host.write("etc/temper/exceptions", TWO_ROWS + "bob group adm 4\n");
            case "a row removed" -> host.write("etc/temper/exceptions", "syslog group adm 4\n");
            case "the file emptied" -> host.write("etc/temper/exceptions", "");
            default -> Files.delete(dir.resolve("etc/temper/exceptions"));
        }
        var result = host.run("--check", "reboot");

        assertThat(result.rc()).as("%s after the act, no ledger line: %s", change, result.err()).isEqualTo(83);
        assertThat(result.err()).contains("host-gates.rows").contains("differs from the ledger's last line");
    }

    /// The control: cloudbb-14's and cloudbb-15's installed rows, terms and ledger as provisioned on 2026-12-09 (6-field lines, no exceptions file) still pass.
    @ParameterizedTest
    @ValueSource(strings = {"ledger-c14", "ledger-c15"})
    void theCloudLedgersOf2026_12_09_withNoExceptionsFile_stillPass(String copy) throws Exception {
        var c15 = Path.of("src", "test", "resources", "gate", copy).toAbsolutePath();

        for (var name : INPUTS) {
            host.writeBytes("etc/temper/" + name, Files.readAllBytes(c15.resolve(name)));
        }
        var result = host.run("--check", "C1");

        assertThat(result.err()).as("the sources match the ledger (C1's own check may answer anything else): %s", result.err())
                                .doesNotContain("ledger").doesNotContain("absent").doesNotContain("unreadable");
        // the instrument: the same host whose last line names another rows md5 is refused at the source check
        host.writeBytes("etc/temper/ledger", Files.readString(c15.resolve("ledger")).replace("provision d0300168", "provision e0300168").getBytes());
        assertThat(host.run("--check", "C1").err()).contains("host-gates.rows differs from the ledger's last line");
    }

    @ParameterizedTest
    @ValueSource(strings = {"host-gates.rows", "terms"})
    void anInputRewrittenWithNoLedgerLine_is83(String input) throws Exception {
        var file = dir.resolve("etc/temper/" + input);

        Files.writeString(file, Files.readString(file) + "# a root cp\n");
        var result = host.run("--check", "reboot");

        assertThat(result.rc()).as("a root write that is not an install act").isEqualTo(83);
        assertThat(result.err()).contains(input + " differs from the ledger's last line");
    }

    @Test
    void aReinstallAppendsALine_andOnlyTheLastGoverns() throws Exception {
        host.write("etc/temper/terms", GateFixture.TERMS + "memfree 1\n");
        assertThat(host.run("--check", "reboot").rc()).as("rewritten, not yet installed").isEqualTo(83);
        host.install("capped-row-apply");
        assertThat(host.run("--check", "reboot").rc()).as("the install act appended its line").isZero();
        assertThat(Files.readAllLines(dir.resolve("etc/temper/ledger"))).hasSize(2);
    }

    /// #307 CTO pick (a): a fresh host's ledger is [provision (the bootstrap's LIB line: md5s of nothing, the inputs not yet installed), seed-host, provision].
    /// The gate reads the LAST line: the shape passes, and line 1 is never read as the inputs' md5s.
    @Test
    void theFreshLedgerShape_provisionSeedHostProvision_passesOnItsLastLine() throws Exception {
        var ledger = dir.resolve("etc/temper/ledger");
        var nothing = "d41d8cd98f00b204e9800998ecf8427e";

        Files.writeString(ledger, "2026-12-04T00:00:00Z provision %s %s rev0 %s\n".formatted(nothing, nothing, GateFixture.SHA));
        host.install("seed-host").install("provision");

        assertThat(Files.readAllLines(ledger).stream().map(l -> l.split(" ")[1]).toList()).containsExactly("provision", "seed-host", "provision");
        assertThat(host.run("--check", "reboot").rc()).as("the last line governs").isZero();
    }

    @Test
    void aHostBeforeItsFirstAct_is83_neverZero() throws Exception {
        Files.delete(dir.resolve("etc/temper/ledger"));
        assertThat(host.run("--check", "reboot").rc()).as("no ledger").isEqualTo(83);
        host.install("capped-row-apply");
        Files.delete(dir.resolve("etc/temper/terms"));
        assertThat(host.run("--check", "reboot").rc()).as("no terms").isEqualTo(83);
        for (var name : INPUTS) Files.deleteIfExists(dir.resolve("etc/temper/" + name));

        Files.delete(dir.resolve("etc/temper"));
        var result = host.run("--check", "reboot");

        assertThat(result.rc()).as("no /etc/temper at all").isEqualTo(83);
        assertThat(result.err()).startsWith("temper-gate: refuse 83 ");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "2026-12-04T00:00:00Z first-act a b rev0\n", "2026-12-04T00:00:00Z first-act a rev0 sha0\n", "garbage\n\n"})
    void aLedgerWithoutAWellFormedLastLine_is83(String content) throws Exception {
        Files.writeString(dir.resolve("etc/temper/ledger"), content);
        assertThat(host.run("--check", "reboot").rc()).isEqualTo(83);
    }

    @ParameterizedTest
    @CsvSource({"seven-fields", "five-fields", "eight-fields-old-form", "uppercase-md5", "double-space", "short-sha", "uppercase-sha", "tab-separator", "two-word-act", "md5-31-hex", "md5-33-hex", "sha-41-hex", "leading-dash-act", "leading-dot-act", "leading-dash-rev", "leading-dot-rev",
                "leading-space", "trailing-space", "bad-utc", "utc-no-zone", "utc-offset", "utc-word"})
    void aLedgerLastLineThatIsNotExactlyTheSixFieldForm_is83(String defect) throws Exception {
        var file = dir.resolve("etc/temper/ledger");
        var good = Files.readString(file).stripTrailing();
        var f = good.split(" ");
        var line = switch (defect) {
            case "seven-fields" -> good + " extra";
            case "five-fields" -> String.join(" ", f[0], f[1], f[2], f[3], f[5]);
            case "eight-fields-old-form" -> String.join(" ", f[0], f[1], f[2], f[2], f[2], f[3], f[4], f[5]);
            case "uppercase-md5" -> good.replace(f[2], f[2].toUpperCase().replace('X', 'A'));
            case "double-space" -> good.replace(f[1] + " ", f[1] + "  ");
            case "short-sha" -> good.substring(0, good.length() - 1);
            case "uppercase-sha" -> good.substring(0, good.length() - 1) + "A";
            case "tab-separator" -> good.replace(f[1] + " ", f[1] + "\t");
            case "two-word-act" -> good.replace(f[1], "seed host");
            case "md5-31-hex" -> good.replace(f[2], f[2].substring(1));
            case "md5-33-hex" -> good.replace(f[2], f[2] + "a");
            case "sha-41-hex" -> good + "a";
            case "leading-dash-act" -> good.replace(f[1], "-" + f[1]);
            case "leading-dot-act" -> good.replace(f[1], "." + f[1]);
            case "leading-dash-rev" -> good.replace(f[4], "-" + f[4]);
            case "leading-dot-rev" -> good.replace(f[4], "." + f[4]);
            case "leading-space" -> " " + good;
            case "trailing-space" -> good + " ";
            case "utc-no-zone" -> good.replace(f[0], "2026-12-04T00:00:00");
            case "utc-offset" -> good.replace(f[0], "2026-12-04T00:00:00+01:00");
            case "utc-word" -> good.replace(f[0], "yesterday");
            default -> good.replace(f[0], "2026-12-04 00:00:00");
        };
        Files.writeString(file, line + "\n");
        assertThat(f).as("the fixture's own line is six fields").hasSize(6);
        assertThat(f[2]).as("the md5 has a letter to upper-case").matches(".*[a-f].*");
        var result = host.run("--check", "reboot");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("ledger is not well formed (a line, or the ending newline)");
    }

    /// C-V245-R1 F4 (C-LEDGER-FORM): the WHOLE ledger is read by the one total reader, not its last line: any bad line, in the middle or the torn
    /// last one, is 83 even when the last line is well formed. The control (every line well formed) is green: aReinstallAppendsALine_andOnlyTheLastGoverns.
    @ParameterizedTest
    @CsvSource({"garbage", "blank", "five-fields", "seven-fields", "uppercase-md5", "double-space", "bad-utc", "two-word-act"})
    void aBadMiddleLedgerLine_is83(String defect) throws Exception {
        var file = dir.resolve("etc/temper/ledger");
        var good = Files.readString(file);
        var f = good.stripTrailing().split(" ");
        var bad = switch (defect) {
            case "garbage" -> "garbage\n";
            case "blank" -> "\n";
            case "five-fields" -> String.join(" ", f[0], f[1], f[2], f[3], f[5]) + "\n";
            case "seven-fields" -> good.stripTrailing() + " extra\n";
            case "uppercase-md5" -> good.replace(f[2], f[2].toUpperCase());
            case "double-space" -> good.replace(f[1] + " ", f[1] + "  ");
            case "bad-utc" -> good.replace(f[0], "yesterday");
            default -> good.replace(f[1], "seed host");
        };

        Files.writeString(file, good + bad + good);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
        var result = host.run("--check", "reboot");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).startsWith("temper-gate: refuse 83 ");
    }

    /// A last line that is well formed but has no newline (a torn append that happened to cut at the end of the text): 83. A pin, green before.
    @Test
    void aWellFormedLastLineWithoutItsNewline_is83() throws Exception {
        var file = dir.resolve("etc/temper/ledger");
        var good = Files.readString(file);

        Files.writeString(file, good + good.stripTrailing());
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));

        assertThat(host.run("--check", "reboot").rc()).isEqualTo(83);
    }

    /// One mutation per gap: a ledger field separator that is anything but one space (a longer run, or a tab) is 83, in each of
    /// the five gaps (the md5 gap, the rev gap and the sha gap are separate positions of the one pattern).
    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3, 4})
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
    @ValueSource(strings = {"host-gates.rows", "terms", "ledger"})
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
    @CsvSource({"host-gates.rows,directory", "terms,directory", "ledger,directory", "host-gates.rows,fifo", "terms,fifo", "ledger,fifo"})
    void anInputThatIsNotARegularFile_is86(String input, String kind) throws Exception {
        var file = dir.resolve("etc/temper/" + input);

        Files.delete(file);
        if (kind.equals("directory")) {
            Files.createDirectory(file);
            // the host's umask may be 002: a group-writable directory would be refused 86 for the wrong reason
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
        } else {
            HermeticProcess.start(HermeticProcess.builder("mkfifo", "-m", "644", file.toString()).inheritIO()).waitFor();
        }
        var result = host.run("--check", "reboot");

        assertThat(result.rc()).as("%s as a %s: the gate neither blocks on it nor reads it", input, kind).isEqualTo(86);
        assertThat(result.err()).contains(input + " is not a regular file");
    }

    @ParameterizedTest
    @ValueSource(strings = {"host-gates.rows", "terms", "ledger"})
    void anAbsentInput_is83_andSaysAbsent(String input) throws Exception {
        Files.delete(dir.resolve("etc/temper/" + input));
        var result = host.run("--check", "reboot");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains(input + " absent");
    }

    @ParameterizedTest
    @ValueSource(strings = {"host-gates.rows", "terms", "ledger"})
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
        var result = host.run("--check", "capped-row");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("row capped-row has no check-form condition");
    }

    @Test
    void aReadRow_hasNothingToRefuse() throws Exception {
        assertThat(host.run("--check", "drift-read").rc()).isZero();
    }
}
