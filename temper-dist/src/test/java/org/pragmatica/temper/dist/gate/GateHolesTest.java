package org.pragmatica.temper.dist.gate;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;


/// C-V227-R1 item 2 (A6a): ONE table of hole kinds, read by all three forms. `--check` and `--parse` refuse a row whose act holds a hole of a
/// removed kind (`{pid}`, `{start}`) or a malformed one with 83, exactly as the act form does: the three forms share the one parse.
///
/// Mutations: a form that does not validate the templates (check, parse); a hole kind kept in the table; a second table (text pin).
class GateHolesTest {
    private static final String STALE = "\nid: h-stale\nkind: read\nact: gate /usr/local/lib/temper-gate/probe %s | target: the host\n";

    @TempDir
    Path dir;

    GateFixture host;

    @BeforeEach
    void quietHost() throws Exception {
        host = new GateFixture(dir);
    }

    private String rowsWith(String hole) {
        return GateFixture.ROWS + STALE.formatted(hole);
    }

    /// The refusal names the file line of the act (1-based) and the hole.
    private static String refusal(String rows, String act, String hole) {
        var lines = rows.split("\n", -1);

        for (var i = 0; i < lines.length; i++) {
            if (lines[i].equals(act)) return "temper-gate: refuse 83 host-gates.rows line " + (i + 1) + ": row h-stale has a malformed hole " + hole + "\n";
        }

        throw new AssertionError("no line " + act);
    }

    private static String staleAct(String hole) {
        return "act: gate /usr/local/lib/temper-gate/probe " + hole + " | target: the host";
    }

    @ParameterizedTest
    @ValueSource(strings = {"{pid}", "{start}", "{bogus}", "{unit}", "{unit:}", "{cid}x", "{BYTES}"})
    void theCheckForm_refusesARowWithAHoleOfARemovedOrMalformedKind_exactlyAsTheActFormDoes(String hole) throws Exception {
        host.write("etc/temper/host-gates.rows", rowsWith(hole)).installed();
        var result = host.run("--check", "drift-read");

        assertThat(result.rc()).as(result.out() + result.err()).isEqualTo(83);
        assertThat(result.err()).isEqualTo(refusal(rowsWith(hole), staleAct(hole), hole));
        assertThat(result.out()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{pid}", "{start}", "{bogus}", "{unit}", "{unit:}", "{cid}x", "{BYTES}"})
    void theParseForm_refusesTheSame(String hole) throws Exception {
        var result = GateFixture.runInstalledWithStdin(rowsWith(hole).getBytes(StandardCharsets.UTF_8), "--parse", "rows");

        assertThat(result.rc()).as(result.out() + result.err()).isEqualTo(83);
        assertThat(result.err()).isEqualTo(refusal(rowsWith(hole), staleAct(hole), hole));
        assertThat(result.out()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{cid}", "{sha256}", "{ts}", "{bytes}", "{unit:a.service|b.service}"})
    void aHoleOfAKeptKind_isAcceptedByBothForms(String hole) throws Exception {
        host.write("etc/temper/host-gates.rows", rowsWith(hole)).installed();
        var check = host.run("--check", "drift-read");
        var parse = GateFixture.runInstalledWithStdin(rowsWith(hole).getBytes(StandardCharsets.UTF_8), "--parse", "rows");

        assertThat(check.rc()).as(check.err()).isZero();
        assertThat(parse.rc()).as(parse.err()).isZero();
        assertThat(parse.out()).contains("row h-stale read 1\n");
    }

    /// C-V227-R1-Q (1): a hole fills exactly one token (host-gates.rows:13-14), so `KEY={hole}` is no gate act: the whole file is refused, naming the line.
    @ParameterizedTest
    @ValueSource(strings = {"MemoryMax={bytes}", "x{cid}", "{cid}@"})
    void aHoleInsideAToken_isRefusedInEveryForm_namingTheLine(String token) throws Exception {
        var rows = GateFixture.ROWS + "\nid: h-stale\nkind: read\n" + staleAct(token) + "\n";

        host.write("etc/temper/host-gates.rows", rows).installed();
        var check = host.run("--check", "drift-read");
        var parse = GateFixture.runInstalledWithStdin(rows.getBytes(StandardCharsets.UTF_8), "--parse", "rows");

        assertThat(check.rc()).as(check.out() + check.err()).isEqualTo(83);
        assertThat(check.err()).isEqualTo(refusal(rows, staleAct(token), token));
        assertThat(parse.rc()).as(parse.out() + parse.err()).isEqualTo(83);
        assertThat(parse.err()).isEqualTo(refusal(rows, staleAct(token), token));
    }

    /// An act with no `| target:` is no act: the same parse refuses it in every form.
    @Test
    void anActWithNoTarget_isRefusedByTheCheckForm() throws Exception {
        host.write("etc/temper/host-gates.rows", GateFixture.ROWS + "\nid: h-notarget\nkind: read\nact: gate /usr/local/lib/temper-gate/probe\n").installed();
        var result = host.run("--check", "drift-read");

        assertThat(result.rc()).as(result.err()).isEqualTo(83);
        assertThat(result.err()).matches("temper-gate: refuse 83 host-gates\\.rows line \\d+: row h-notarget has an act that is not '<template> \\| target: <predicate>'\n");
    }

    /// One table: the hole kinds are listed in exactly one place, which both the shape check and the token fit read.
    @Test
    void theHoleKindsAreOneTable() throws Exception {
        var lines = Files.readAllLines(GateFixture.GATE).stream().filter(l -> !l.stripLeading().startsWith("#")).toList();
        var tables = lines.stream().filter(l -> l.matches("^[A-Z_]*HOLE[A-Z_]* = \\{.*")).toList();
        var text = String.join("\n", lines);
        var table = text.substring(text.indexOf("HOLES = {"), text.indexOf("\n\n", text.indexOf("HOLES = {")));

        assertThat(tables).as("one table of hole kinds").hasSize(1);
        assertThat(tables.getFirst()).startsWith("HOLES = {");
        assertThat(table).contains("\"cid\"", "\"sha256\"", "\"ts\"", "\"bytes\"", "\"unit\"");
        assertThat(List.copyOf(lines)).noneMatch(l -> l.contains("HOLE_ALPHABET") || l.contains("HOLE_DECIMAL"));
    }
}
