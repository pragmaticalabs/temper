package org.pragmatica.temper.v2.ops.gate;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;


/// The total parse (B1 fix round 1, item R): the rows file is parsed by ONE reader whose grammar covers every
/// byte, or the file is refused (83); every id (a row, an argv token) matches one id grammar and is unique after
/// case folding; every integer the gate reads is a canonical decimal; `--parse rows` (the bytes on stdin) emits what that reader parsed, so the
/// lint shares it.
///
/// Failure inputs, each 83: a repeated `id:` ([#aRepeatedRowId_is83]); a malformed row line ([#aMalformedRowLine_is83]);
/// `--check $'kiln-stop\n'` ([#anArgvTokenOutsideTheIdGrammar_is83]); an empty rows file ([#anEmptyRowsFile_is83]).
///
/// Mutations: any one grammar rule dropped (each parameter of the tests above names the rule it pins); `--parse` taking a
/// path, or not through the one reader ([#parse_emitsTheCanonicalForm_ofTheBytesGiven],
/// [#parse_refusesWhatCheckRefuses]).
class GateTotalTest {
    @TempDir
    Path dir;

    GateFixture host;

    @BeforeEach
    void quietHost() throws Exception {
        host = new GateFixture(dir);
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private GateFixture.Result checkWith(String file, String text) throws Exception {
        host.writeBytes("etc/temper/" + file, bytes(text)).installed();

        return host.run("--check", "reboot");
    }

    /// The lint pipes the rows file in on stdin; no path is given.
    private GateFixture.Result parseWith(String text) throws Exception {
        return GateFixture.runInstalledWithStdin(bytes(text), "--parse", "rows");
    }

    private static final String ONE = "id: extra\nkind: read\nact: gate /usr/local/lib/temper-v2/gate/x | target: the host\n";

    static Stream<String> badRows() {
        return Stream.of(
                // a repeated id: exact, differing in case only, again inside the same block
                GateFixture.ROWS + "\nid: reboot\nkind: read\n",
                GateFixture.ROWS + "\nid: REBOOT\nkind: read\n",
                GateFixture.ROWS + "\nid: Reboot\nkind: read\n",
                GateFixture.ROWS + "\nid: c7\nkind: read\n",
                "id: a\nkind: read\nid: a\n",
                // a malformed line, in a block or after one
                GateFixture.ROWS + "\nid:x\nkind: read\n",
                GateFixture.ROWS.replace("id: C1\nkind: confined", "id:C1\nkind: confined"),
                GateFixture.ROWS.replace("kind: reaching\nact: gate /usr/bin/systemctl reboot", "kind:reaching\nact: gate /usr/bin/systemctl reboot"),
                GateFixture.ROWS + "\n" + ONE + " kind: read\n",
                GateFixture.ROWS + "\n" + ONE + "kind:\n",
                GateFixture.ROWS + "\n" + ONE + "kind: \n",
                GateFixture.ROWS + "\n" + ONE + "nothing to see here\n",
                GateFixture.ROWS + "\n" + ONE + "Frobnicate: x\n",
                GateFixture.ROWS + "\n" + ONE + "frobnicate: x\n",
                GateFixture.ROWS + "\n" + ONE + "Kind: read\n",
                GateFixture.ROWS + "\n" + ONE + "kind:  read\n",
                GateFixture.ROWS + "\n" + ONE + "kind : read\n",
                // a value that starts with a second space, under a key whose value no other rule reads
                GateFixture.ROWS + "\n" + ONE + "other:  x\n",
                GateFixture.ROWS + "\n" + ONE + "breaks:   x\n",
                // bytes the one strict reader refuses before any line is read: --parse must refuse them as --check does
                GateFixture.ROWS + "\n" + ONE + "other: caf\u00e9\n",
                GateFixture.ROWS + "\n" + ONE + "other: x\r\n",
                GateFixture.ROWS + "\n" + ONE + "other: x\u001cy\n",
                GateFixture.ROWS + "\n" + ONE + "other: x \n",
                GateFixture.ROWS + "\n" + ONE + "other: x",
                // an id line without a blank line before it: its keys would land on the previous row
                GateFixture.ROWS.replace("\nid: C1\n", "id: C1\n"),
                GateFixture.ROWS + "id: x\nkind: read\n",
                // a dropped row id (any case): a ledger-verified file must not carry one
                GateFixture.ROWS + "\nid: kiln-stop\nkind: read\n",
                GateFixture.ROWS + "\nid: Kiln-Stop\nkind: read\n",
                GateFixture.ROWS + "\nid: UNSEED\nkind: read\n",
                // an id outside the id grammar
                GateFixture.ROWS + "\nid: -x\nkind: read\n",
                GateFixture.ROWS + "\nid: a b\nkind: read\n",
                GateFixture.ROWS + "\nid: a/b\nkind: read\n",
                // a key outside any block, a key twice in one block, a block with no kind, a kind or an act that is no kind or act
                "kind: read\n" + GateFixture.ROWS,
                GateFixture.ROWS + "\nid: x\nkind: read\nkind: confined\n",
                GateFixture.ROWS + "\nid: x\nact: gate /a | target: t\n",
                GateFixture.ROWS + "\nid: x\nkind: bogus\n",
                GateFixture.ROWS + "\nid: x\nkind: read\nact: frob /a\n",
                GateFixture.ROWS + "\nid: x\nkind: read\nact:gate /a\n",
                // empty or without a row
                "",
                "\n",
                "# only a note\n",
                "# one\n\n# two\n");
    }

    @ParameterizedTest
    @MethodSource("badRows")
    void aMalformedRowsFile_is83_throughCheckAndThroughParse(String text) throws Exception {
        var check = checkWith("host-gates.rows", text);
        var parse = parseWith(text);

        assertThat(check.rc()).as(text).isEqualTo(83);
        assertThat(check.out()).isEmpty();
        assertThat(check.err()).contains("host-gates.rows");
        assertThat(parse.rc()).as(text).isEqualTo(83);
        assertThat(parse.out()).isEmpty();
        assertThat(parse.err()).contains("host-gates.rows");
    }

    @Test
    void aRepeatedRowId_is83() throws Exception {
        var result = checkWith("host-gates.rows", GateFixture.ROWS + "\nid: reboot\nkind: read\n");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("host-gates.rows repeats row id reboot");
    }

    @Test
    void aRowIdDifferingOnlyInCase_isTheSameId() throws Exception {
        var result = checkWith("host-gates.rows", GateFixture.ROWS + "\nid: REBOOT\nkind: read\n");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("host-gates.rows repeats row id REBOOT");
    }

    @Test
    void aMalformedRowLine_is83_andNamesTheLine() throws Exception {
        var result = checkWith("host-gates.rows", "# note\n\nid:x\nkind: read\n");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("host-gates.rows line 3 is not '<key>: <value>'");
    }

    @Test
    void anIdLineInsideABlock_is83_notAKeyOfThePreviousRow() throws Exception {
        var result = checkWith("host-gates.rows", "id: a\nkind: read\nid: b\nkind: read\n");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("host-gates.rows line 3 starts a row inside a row");
    }

    @Test
    void aKeyOutsideAnyBlock_is83() throws Exception {
        var result = checkWith("host-gates.rows", "kind: read\n");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("host-gates.rows line 1 is outside any row");
    }

    @Test
    void aKeyTwiceInOneBlock_is83() throws Exception {
        var result = checkWith("host-gates.rows", "id: a\nkind: read\nkind: read\n");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("host-gates.rows line 3 repeats key kind");
    }

    @Test
    void aRowWithNoKind_is83() throws Exception {
        var result = checkWith("host-gates.rows", "id: a\nact: gate /a | target: t\n");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("host-gates.rows row a has no kind");
    }

    @Test
    void anEmptyRowsFile_is83() throws Exception {
        var result = checkWith("host-gates.rows", "");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("host-gates.rows is empty");
    }

    @Test
    void aRowsFileWithNoRow_is83() throws Exception {
        var result = checkWith("host-gates.rows", "# a note\n\n");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("host-gates.rows holds no row");
    }

    @Test
    void aWellFormedRowsFile_withNotesBetweenAndInsideBlocks_isAccepted() throws Exception {
        var text = "# top\n\n# a note above a block\nid: a\n# a note inside\nkind: read\nact: gate /x | target: t\n\n\n# end\n";

        assertThat(checkWith("host-gates.rows", text).rc()).isEqualTo(80);
        assertThat(parseWith(text).out()).isEqualTo("row a read 1\n");
    }

    // ---- argv

    @ParameterizedTest
    @ValueSource(strings = {"kiln-stop\n", "reboot\n", "\nreboot", "-x", "re boot", "reboot ", " reboot", "", "reböot", "reboot\t", "re/boot",
                            "re;boot", "--", "reboot\r", ".reboot", "_reboot"})
    void anArgvTokenOutsideTheIdGrammar_is83(String token) throws Exception {
        var installed = GateFixture.runInstalled("--check", token);
        var seamed = host.installed().run("--check", token);
        var act = GateFixture.runInstalled(token, "--", "/usr/bin/true");

        for (var result : List.of(installed, seamed, act)) {
            assertThat(result.rc()).as("'" + token + "'").isEqualTo(83);
            assertThat(result.err()).startsWith("temper-gate: refuse 83 ");
            assertThat(result.out()).isEmpty();
        }
    }

    @Test
    void aTrailingNewlineOnADroppedId_isRefusedAsAnId_beforeAnySourceIsRead() throws Exception {
        var result = GateFixture.runInstalled("--check", "kiln-stop\n");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("is not a row id");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Kiln-Stop", "KILN-STOP", "Unseed", "V1-Controller-Restart", "Seed-Host", "Controller-Deploy"})
    void aDroppedIdInAnyCase_isRefusedAsDropped_beforeAnySourceIsRead(String token) throws Exception {
        var result = GateFixture.runInstalled("--check", token);

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("row " + token + " is dropped");
        assertThat(result.out()).isEmpty();
    }

    @Test
    void aDroppedIdInAnyCase_isRefusedAsDropped_evenWhenTheRowsFileHoldsIt() throws Exception {
        // a file the parse refuses (83, host-gates.rows) is covered by badRows; this is the argv half: the row is there, the id is dropped
        var result = host.installed().run("--check", "Kiln-Stop");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("row Kiln-Stop is dropped");
    }

    @ParameterizedTest
    @ValueSource(strings = {"REBOOT", "Reboot", "rEbOoT", "c7", "C7", "LOGIN-CAP-OOM"})
    void aRowIdInAnyCase_isTheOneRow_byLookupAndByCondition(String token) throws Exception {
        host.installed();
        var result = host.run("--check", token);

        assertThat(result.rc()).as(result.err()).isZero();
        assertThat(result.out()).isEqualTo("temper-gate: check %s ok\n".formatted(token));
    }

    @ParameterizedTest
    @ValueSource(strings = {"RESIDUE-ROW", "Residue-Row"})
    void aRowIdInAnyCase_refusesWithTheResidueOfThatRow(String token) throws Exception {
        host.write("etc/temper/host-gates.rows", GateCheckTest.RESIDUE_ROWS).installed();
        var result = host.run("--check", token);

        assertThat(result.rc()).isEqualTo(82);
        assertThat(result.out()).isEqualTo("residue: a residue line\n");
    }

    @ParameterizedTest
    @ValueSource(strings = {"reboot", "C7", "a", "A0", "a.b", "a_b", "a-b", "Z9._-"})
    void anIdInTheGrammar_isNotRefusedAsAToken(String token) throws Exception {
        var result = GateFixture.runInstalled("--check", token);

        assertThat(result.err()).doesNotContain("is not a row id");
    }

    // ---- --parse rows, the bytes on stdin (C-GATE-PARSE: no byte of a caller-supplied path reaches an open())

    /// The bound: the largest legal rows file x 2 (the largest on record is 41,708 bytes; rounded up to 64 KiB, doubled).
    static final int CAP = 2 * 64 * 1024;

    @Test
    void parse_emitsTheCanonicalForm_ofTheBytesGiven() throws Exception {
        var rows = parseWith(GateFixture.ROWS);

        assertThat(rows.rc()).isZero();
        assertThat(rows.out()).isEqualTo("""
                                         row reboot reaching 1
                                         row login-cap-oom reaching 1
                                         row C7 reaching 2
                                         row system-cap-oom reaching 1
                                         row capped-row capped 1
                                         row C1 confined 0
                                         row drift-read read 1
                                         """);
    }

    @Test
    void parse_readsOnlyStdin_notTheInstalledFiles() throws Exception {
        host.installed();
        var result = parseWith("id: other\nkind: read\nact: gate /x | target: t\n");

        assertThat(result.rc()).isZero();
        assertThat(result.out()).isEqualTo("row other read 1\n");
    }

    @Test
    void parse_refusesWhatCheckRefuses() throws Exception {
        var result = parseWith("id:x\nkind: read\n");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("host-gates.rows");
        assertThat(result.out()).isEmpty();
    }

    /// Each of these gives 83 with stdin left open and never closed: a gate that read stdin would block until the harness times
    /// the case out, so a pass means no read. `/dev/zero` and the symlink and the FIFO are the failure inputs of v217d H1.
    @ParameterizedTest
    @ValueSource(strings = {"--parse", "--parse hosts", "--parse hosts.map", "--parse host-gates.rows", "--parse ROWS", "--parse Hosts", "--parse rows extra",
                            "--parse rows rows", "--parse hosts --parse", "--parse /dev/zero", "--parse /dev/stdin",
                            "--parse x --check", "--parse -"})
    @Timeout(30)
    void parse_withAnythingButOneKindToken_is83_beforeStdinIsRead(String line) throws Exception {
        var result = GateFixture.runInstalledWithStdin(null, line.split(" "));

        assertThat(result.rc()).as(line).isEqualTo(83);
        assertThat(result.out()).isEmpty();
        assertThat(result.err()).contains("--parse takes one of: rows (the bytes on stdin)");
    }

    /// C-V227-R2 item 3: the same refusals killed by an ASSERTION, not by a hang. Stdin is FINITE here (a valid rows file, then EOF), so a gate that
    /// skips the token-count check does not block: it reads the rows and answers 0, and `rc == 83` fails. The control is the one-token form with the
    /// same bytes (answers 0), so the 83 below is the token count's doing and not the input's.
    @ParameterizedTest
    @ValueSource(strings = {"--parse", "--parse rows extra", "--parse rows rows", "--parse hosts", "--parse hosts --parse", "--parse x --check", "--parse -"})
    @Timeout(30)
    void parse_withTheWrongTokenCount_is83_evenWhenStdinIsFiniteAndValid(String line) throws Exception {
        var control = GateFixture.runInstalledWithStdin(bytes(GateFixture.ROWS), "--parse", "rows");
        var result = GateFixture.runInstalledWithStdin(bytes(GateFixture.ROWS), line.split(" "));

        assertThat(control.rc()).as("the control: the one-token form accepts these bytes: " + control.err()).isZero();
        assertThat(result.rc()).as(line + " | " + result.out() + result.err()).isEqualTo(83);
        assertThat(result.out()).isEmpty();
        assertThat(result.err()).contains("--parse takes one of: rows (the bytes on stdin)");
    }

    @Test
    @Timeout(30)
    void parse_ofASymlinkToDevZero_is83_andNothingIsOpened() throws Exception {
        var link = dir.resolve("x").resolve("hosts.map");

        Files.createDirectories(link.getParent());
        Files.createSymbolicLink(link, Path.of("/dev/zero"));
        var result = GateFixture.runInstalledWithStdin(null, "--parse", link.toString());

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.out()).isEmpty();
    }

    @Test
    @Timeout(30)
    void parse_ofAFifoPath_is83_andNothingIsOpened() throws Exception {
        var fifo = dir.resolve("x").resolve("hosts.map");

        Files.createDirectories(fifo.getParent());
        var made = HermeticProcess.start(HermeticProcess.builder("mkfifo", fifo.toString()).inheritIO()).waitFor();

        assertThat(made).isZero();
        // a gate that opened this for reading would block in open(2): the harness's 60 s would expire
        var result = GateFixture.runInstalledWithStdin(null, "--parse", fifo.toString());

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.out()).isEmpty();
    }

    @Test
    @Timeout(30)
    void parse_ofARegularFilePath_is83_theGateTakesNoPath() throws Exception {
        var file = dir.resolve("lint").resolve("hosts.map");

        Files.createDirectories(file.getParent());
        Files.writeString(file, "a b c\n");
        var result = GateFixture.runInstalledWithStdin("a b c\n".getBytes(StandardCharsets.UTF_8), "--parse", file.toString());

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.out()).isEmpty();
    }

    private static byte[] rowsOfLength(int length) {
        var head = "id: a\nkind: read\n";
        var filler = new StringBuilder(head);

        while (length - filler.length() > 0) {
            var room = length - filler.length();

            filler.append('#').append("x".repeat(Math.max(0, Math.min(room - 2, 79)))).append('\n');
        }

        return bytes(filler.toString());
    }

    @Test
    void parse_ofExactlyTheCap_isParsed() throws Exception {
        var input = rowsOfLength(CAP);

        assertThat(input).hasSize(CAP);
        var result = GateFixture.runInstalledWithStdin(input, "--parse", "rows");

        assertThat(result.rc()).isZero();
        assertThat(result.out()).isEqualTo("row a read 0\n");
    }

    @Test
    @Timeout(30)
    void parse_ofCapPlusOneBytes_is83_beforeParsing() throws Exception {
        var input = rowsOfLength(CAP + 1);

        assertThat(input).hasSize(CAP + 1);
        var result = GateFixture.runInstalledWithStdin(input, "--parse", "rows");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.out()).isEmpty();
        assertThat(result.err()).contains("exceeds " + CAP + " bytes");
    }

    @Test
    @Timeout(30)
    void parse_ofCapPlusOneBytesThatAreNotEvenText_isTheCapRefusal_notTheGrammarOne() throws Exception {
        var result = GateFixture.runInstalledWithStdin(new byte[CAP + 1], "--parse", "rows");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("exceeds " + CAP + " bytes");
    }
}
