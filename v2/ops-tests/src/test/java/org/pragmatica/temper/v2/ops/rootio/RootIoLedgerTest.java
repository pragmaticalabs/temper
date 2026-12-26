package org.pragmatica.temper.v2.ops.rootio;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;

/// `root-io ledger-append [--utc STAMP] LEDGER FIELD...` (C-B5-GAPS3, Q-ledger): the ONE writer of the 6-field change-ledger line
/// `<UTC> <act> <md5 rows> <md5 terms> <rev> <sha>` (C-LEDGER-FORM as amended by C-134N 3). root-io joins UTC (its own clock, or `--utc`) and
/// the FIELDs with single spaces, checks the line against a grammar constant inside root-io (never an import of ledger_form.py), and
/// REFUSES before writing anything. [#theCorpus_isAcceptedAndRefusedIdenticallyByRootIoAndTheGateReader] pins that constant against the
/// reader of `ops/v2/gate/lib/ledger_form.py`. Every test names the line it pins.
class RootIoLedgerTest {
    static final int OK = 0;
    static final int USAGE = 2;
    static final int REFUSE = 12;
    static final Path FORM_DIR = Path.of("..", "..", "ops", "v2", "gate", "lib").toAbsolutePath().normalize();
    static final String LEDGER = "/etc/ledger";
    static final String MD5_A = "0123456789abcdef0123456789abcdef";
    static final String MD5_B = "fedcba9876543210fedcba9876543210";
    static final String SHA = "0123456789abcdef0123456789abcdef01234567";
    static final String UTC = "2026-12-06T13:00:00Z";
    static final String FIRST = UTC + " provision " + MD5_A + " " + MD5_B + " rev-1 " + SHA;
    static final Pattern STAMP = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z");

    @TempDir
    Path tmp;

    RootIoFixture fx;

    @BeforeEach
    void fixture() throws Exception {
        fx = new RootIoFixture(tmp);
    }

    private Path ledger(String content) throws IOException {
        return fx.file(LEDGER, content);
    }

    private Path ledgerPath() {
        return fx.root.resolve("etc/ledger");
    }

    private RootIoFixture.Out append(String stamp, String... fields) throws Exception {
        var args = new ArrayList<String>(List.of("ledger-append"));

        if (stamp != null) {
            args.addAll(List.of("--utc", stamp));
        }
        args.add(LEDGER);
        args.addAll(List.of(fields));
        return fx.call().run(args.toArray(String[]::new));
    }

    private static String[] fieldsOf(String line) {
        var all = line.split(" ", -1);

        return List.of(all).subList(1, all.length).toArray(String[]::new);
    }

    private RootIoFixture.Out appendLine(String line) throws Exception {
        return append(line.split(" ", -1)[0], fieldsOf(line));
    }

    @Test
    void aValidLineIsAppendedWithSingleSpacesAndOneNewline() throws Exception {
        ledger(FIRST + "\n");

        var out = append("2026-12-06T14:00:00Z", "seed-host", MD5_B, MD5_A, "rev-2", SHA);

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(fx.text(ledgerPath())).as("<<the old line is kept, the new one is composed, ends in one newline>>")
                                         .isEqualTo(FIRST + "\n2026-12-06T14:00:00Z seed-host " + MD5_B + " " + MD5_A + " rev-2 " + SHA + "\n");
    }

    @Test
    void theLastLineOfALongerLedgerGoverns() throws Exception {
        ledger(FIRST + "\n" + FIRST + "\n");

        var out = append("2026-12-06T14:00:00Z", "seed-host", MD5_B, MD5_A, "rev-2", SHA);

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(fx.text(ledgerPath())).as("<<a ledger of two lines takes a third: only the last line is judged>>")
                                         .isEqualTo(FIRST + "\n" + FIRST + "\n2026-12-06T14:00:00Z seed-host " + MD5_B + " " + MD5_A + " rev-2 " + SHA + "\n");
    }

    @Test
    void aLedgerLargerThanOneReadChunkIsReadWhole() throws Exception {
        var lines = new StringBuilder();

        for (var i = 0; i < 20000; i++) {
            lines.append(FIRST).append('\n');
        }
        ledger(lines.toString());
        var out = append("2026-12-06T14:00:00Z", "seed-host", MD5_B, MD5_A, "rev-2", SHA);

        assertThat(out.rc()).as("<<more than 1 MiB: the last line is the one judged>> " + out.err()).isEqualTo(OK);
        assertThat(fx.text(ledgerPath())).endsWith("2026-12-06T14:00:00Z seed-host " + MD5_B + " " + MD5_A + " rev-2 " + SHA + "\n");
    }

    @Test
    void anAbsentLedgerIsCreatedWithItsFirstLineAtMode0644() throws Exception {
        var out = append(UTC, "provision", MD5_A, MD5_B, "rev-1", SHA);

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(fx.text(ledgerPath())).isEqualTo(FIRST + "\n");
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(ledgerPath()))).as("<<readable by the gate whatever the umask>>").isEqualTo("rw-r--r--");
    }

    @Test
    void withoutUtcTheLineStartsWithRootIosOwnStamp() throws Exception {
        var out = append(null, "provision", MD5_A, MD5_B, "rev-1", SHA);
        var written = fx.text(ledgerPath());

        assertThat(out.rc()).as(out.err()).isEqualTo(OK);
        assertThat(written).as("<<own clock>>").endsWith(" provision " + MD5_A + " " + MD5_B + " rev-1 " + SHA + "\n");
        assertThat(STAMP.matcher(written.substring(0, written.indexOf(' '))).matches()).as(written).isTrue();
    }

    @ParameterizedTest(name = "refused: {0}")
    @ValueSource(strings = {
        "2026-12-06T13:00:00Z provision 0123456789abcdef0123456789abcdef fedcba9876543210fedcba9876543210 rev-1 extra 0123456789abcdef0123456789abcdef01234567",
        "2026-12-06T13:00:00Z provision 0123456789abcdef0123456789abcdef fedcba9876543210fedcba9876543210 0123456789abcdef0123456789abcdef01234567",
        "2026-12-06T13:00:00Z provision 0123456789ABCDEF0123456789abcdef fedcba9876543210fedcba9876543210 rev-1 0123456789abcdef0123456789abcdef01234567",
        "2026-12-06T13:00:00Z  0123456789abcdef0123456789abcdef fedcba9876543210fedcba9876543210 rev-1 0123456789abcdef0123456789abcdef01234567",
        "2026-12-06 13:00:00 provision 0123456789abcdef0123456789abcdef fedcba9876543210fedcba9876543210 rev-1 0123456789abcdef0123456789abcdef01234567",
        "2026-12-06T13:00:00 provision 0123456789abcdef0123456789abcdef fedcba9876543210fedcba9876543210 rev-1 0123456789abcdef0123456789abcdef01234567",
        "2026-12-06T13:00:00Z provision 0123456789abcdef0123456789abcdef fedcba9876543210fedcba9876543210 rev-1 0123456789abcdef0123456789abcdef0123456",
        "2026-12-06T13:00:00Z provision 0123456789abcdef0123456789abcdef fedcba9876543210fedcba9876543210 rev-1 0123456789ABCDEF0123456789abcdef01234567",
        "2026-12-06T13:00:00Z provision 0123456789abcdef0123456789abcdef fedcba9876543210fedcba9876543210 rev-1 0123456789abcdef0123456789abcdef01234567 "
    })
    void aMalformedLineIsRefusedAndNothingIsWritten(String line) throws Exception {
        ledger(FIRST + "\n");

        var out = appendLine(line);

        assertThat(out.rc()).as("<<REFUSE, not usage and not FAIL>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).startsWith("REFUSE").doesNotContain("may have changed");
        assertThat(fx.text(ledgerPath())).as("<<the ledger is byte-for-byte as it was>>").isEqualTo(FIRST + "\n");
    }

    @Test
    void aMalformedLineIsRefusedOnAnAbsentLedgerWithoutCreatingIt() throws Exception {
        var out = append(UTC, "a b", MD5_A, MD5_B, "rev-1", SHA);

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(ledgerPath()).as("<<nothing was created>>").doesNotExist();
    }

    /// No NUL case: an argv cannot carry one (the JVM refuses it before root-io runs), so root-io is never handed one.
    @ParameterizedTest(name = "a field holding {0} is refused")
    @ValueSource(strings = {"x\n2026", "a\tb", "a\u007fb", "café"})
    void aFieldWithAControlOrNonAsciiCharacterIsRefused(String act) throws Exception {
        ledger(FIRST + "\n");

        var out = append(UTC, act, MD5_A, MD5_B, "rev-1", SHA);

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(fx.text(ledgerPath())).isEqualTo(FIRST + "\n");
    }

    @ParameterizedTest(name = "a ledger whose last line is {0} refuses the append")
    @ValueSource(strings = {"torn", "malformed", "unterminated"})
    void aLedgerWhoseLastLineIsNotWellFormedRefusesTheAppend(String kind) throws Exception {
        var damaged = switch (kind) {
            case "torn" -> FIRST + "\n" + FIRST.substring(0, 50);
            case "malformed" -> FIRST + "\nnot a ledger line\n";
            default -> FIRST;
        };

        ledger(damaged);
        var out = append("2026-12-06T14:00:00Z", "seed-host", MD5_B, MD5_A, "rev-2", SHA);

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).doesNotContain("may have changed");
        assertThat(fx.text(ledgerPath())).as("<<the reader would give 83 for this ledger; root-io adds nothing to it>>").isEqualTo(damaged);
    }

    @Test
    void aLedgerThatIsALinkIsRefusedAndItsTargetIsUntouched() throws Exception {
        var torn = FIRST + "\n" + FIRST.substring(0, 50);
        var target = fx.file("/etc/elsewhere", torn);

        Files.createSymbolicLink(ledgerPath(), target);
        var out = append("2026-12-06T14:00:00Z", "seed-host", MD5_B, MD5_A, "rev-2", SHA);

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<refused as a link, never read through it (the target's last line is torn)>>").contains("symlink");
        assertThat(fx.text(target)).isEqualTo(torn);
    }

    @Test
    void aTabWhereTheFieldSeparatorBelongsIsRefusedAndNothingIsWritten() throws Exception {
        var out = append(UTC, "provision\t" + MD5_A, MD5_B, "rev-1", SHA);

        assertThat(out.rc()).as("<<a tab is not a single space: the line is refused>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("not a ledger line");
        assertThat(ledgerPath()).as("<<nothing written>>").doesNotExist();
    }

    @Test
    void aTightLedgerDirectoryIsRefusedAsNotARegularFileNeverReadAsAFile() throws Exception {
        Files.createDirectories(ledgerPath());
        Files.setPosixFilePermissions(ledgerPath(), PosixFilePermissions.fromString("rwxr-xr-x"));

        var out = append(UTC, "provision", MD5_A, MD5_B, "rev-1", SHA);

        assertThat(out.rc()).as("<<a directory ledger is REFUSE, not a FAIL from reading it>> " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).as("<<the ledger read names why>>").contains("is not a regular file");
    }

    @Test
    void aLedgerThatIsADirectoryOrWithAMissingParentIsNotWritten() throws Exception {
        Files.createDirectories(ledgerPath());
        var dir = append(UTC, "provision", MD5_A, MD5_B, "rev-1", SHA);
        var noParent = fx.call().run("ledger-append", "/nodir/ledger", UTC, "provision", MD5_A, MD5_B, "rev-1", SHA);

        assertThat(dir.rc()).as("<<a directory is no ledger: REFUSE>> " + dir.err()).isEqualTo(REFUSE);
        assertThat(noParent.rc()).as(noParent.err()).isNotEqualTo(OK);
        assertThat(fx.root.resolve("nodir")).doesNotExist();
    }

    @Test
    void usageErrorsWriteNothing() throws Exception {
        ledger(FIRST + "\n");

        assertThat(fx.call().run("ledger-append").rc()).as("<<no ledger path>>").isEqualTo(USAGE);
        assertThat(fx.call().run("ledger-append", "--utc").rc()).as("<<--utc wants a value>>").isEqualTo(USAGE);
        assertThat(fx.call().run("ledger-append", "--nope", LEDGER, "x").rc()).as("<<unknown option>>").isEqualTo(USAGE);
        assertThat(fx.call().run("ledger-append", "etc/ledger", "x").rc()).as("<<relative ledger path>>").isNotEqualTo(OK);
        assertThat(append(UTC, "provision", MD5_A, MD5_B, "rev-1", SHA, "x").rc()).as("<<the line itself is checked, not the argument count>>").isEqualTo(REFUSE);
        assertThat(fx.call().run("ledger-append", "--utc", UTC, LEDGER + "/", "provision", MD5_A, MD5_B, "rev-1", SHA).rc()).as("<<a trailing slash names a directory>>").isEqualTo(REFUSE);
        assertThat(fx.text(ledgerPath())).isEqualTo(FIRST + "\n");
    }

    /// The one corpus: root-io's grammar constant and ledger_form.py's reader accept and refuse the same lines. `accepted` lines are appended to
    /// an empty ledger and the reader must take the result; refused lines must leave the ledger empty and the reader must refuse `line\n`.
    @Test
    void theCorpus_isAcceptedAndRefusedIdenticallyByRootIoAndTheGateReader() throws Exception {
        var accepted = List.of(FIRST,
                               "2026-12-06T13:00:00Z a " + MD5_A + " " + MD5_B + " r " + SHA,
                               "1999-01-01T00:00:00Z Z.9_x-y " + MD5_B + " " + MD5_A + " 1.0-rc.4 " + SHA,
                               "2026-12-06T13:00:00Z a " + MD5_A + " " + MD5_B + " 9abc " + SHA.toLowerCase());
        var refused = List.of(FIRST + " extra",
                              FIRST.replace(" rev-1", ""),
                              FIRST.replace(MD5_A, MD5_A.toUpperCase()),
                              FIRST.replace(MD5_B, MD5_B.substring(1)),
                              FIRST.replace(MD5_B, MD5_B + "0"),
                              FIRST.replace("provision ", "provision  "),
                              FIRST.replace(" provision", "  provision"),
                              FIRST.replace("T13", " 13"),
                              FIRST.replace("Z provision", " provision"),
                              FIRST.replace("2026-12-06", "26-12-06"),
                              FIRST.replace(SHA, SHA.substring(1)),
                              FIRST.replace(SHA, SHA + "0"),
                              FIRST.replace(SHA, SHA.toUpperCase()),
                              FIRST.replace("provision", "-provision"),
                              FIRST.replace("rev-1", ".rev"),
                              FIRST + " ",
                              " " + FIRST,
                              FIRST.substring(FIRST.indexOf(' ')),
                              FIRST.replace("Z provision", "Z\tprovision"),
                              FIRST.replace("rev-1 ", "rev-1\t"),
                              "",
                              "provision");

        for (var line : accepted) {
            assertThat(verdictOfRootIo(line)).as("<<root-io on [%s]>>", line).isTrue();
            assertThat(verdictOfReader(Files.readString(ledgerPath()))).as("<<reader on what root-io wrote for [%s]>>", line).isTrue();
            Files.delete(ledgerPath());
        }
        for (var line : refused) {
            assertThat(verdictOfRootIo(line)).as("<<root-io on [%s]>>", line).isFalse();
            assertThat(ledgerPath()).as("<<nothing written for [%s]>>", line).doesNotExist();
            assertThat(verdictOfReader(line + "\n")).as("<<reader on [%s]>>", line).isFalse();
        }
        var torn = FIRST + "\n" + FIRST.substring(0, 50);

        ledger(torn);
        assertThat(append("2026-12-06T14:00:00Z", "seed-host", MD5_B, MD5_A, "rev-2", SHA).rc()).as("<<root-io on a torn ledger>>").isEqualTo(REFUSE);
        assertThat(verdictOfReader(torn)).as("<<reader on the torn ledger>>").isFalse();
    }

    private boolean verdictOfRootIo(String line) throws Exception {
        var out = appendLine(line);

        assertThat(out.rc()).as(out.err()).isIn(OK, REFUSE);
        return out.rc() == OK;
    }

    private boolean verdictOfReader(String ledgerText) throws Exception {
        var file = Files.createTempFile(tmp, "ledger", ".txt");

        Files.writeString(file, ledgerText);
        var script = "import sys; sys.path.insert(0, sys.argv[1]); import ledger_form; "
                     + "sys.exit(0 if ledger_form.ledger_last_line(open(sys.argv[2], 'rb').read()) is not None else 1)";
        var builder = HermeticProcess.cleared(HermeticProcess.builder(new ArrayList<>(List.of("python3", "-I", "-S", "-B", "-c", script, FORM_DIR.toString(), file.toString()))));

        builder.redirectErrorStream(true);
        var process = HermeticProcess.start(builder);

        assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
        var rc = process.exitValue();

        assertThat(rc).as("<<the reader answers 0 or 1>>").isIn(0, 1);
        return rc == 0;
    }
}
