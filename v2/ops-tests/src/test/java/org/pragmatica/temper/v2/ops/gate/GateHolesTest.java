package org.pragmatica.temper.v2.ops.gate;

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

    /// C-V227-R2 item 2: the same whole-file refusal in the ACT form (`temper-gate <row> -- <argv...>`, which reads the rows file through the same parse),
    /// for a row that is not the broken one: the act form is refused 83 naming the line, and nothing is exec'd (the exec seam's record is empty). The
    /// control is the same call over the rows without the broken row: it reaches the exec seam.
    @ParameterizedTest
    @ValueSource(strings = {"MemoryMax={bytes}", "x{cid}", "{cid}@"})
    void aHoleInsideAToken_isRefusedByTheActForm_namingTheLine_andNothingIsExecd(String token) throws Exception {
        var rows = GateFixture.ROWS + "\nid: h-stale\nkind: read\n" + staleAct(token) + "\n";
        var record = dir.resolve("exec.record");

        host.write("etc/passwd", GateActTest.PASSWD);
        host.write("proc/1/limits", "Limit                     Soft Limit           Hard Limit           Units\n"
                                    + "Max cpu time              unlimited            unlimited            seconds\n");
        host.write("etc/temper/host-gates.rows", GateFixture.ROWS).installed();
        var control = act("reboot", record);

        host.write("etc/temper/host-gates.rows", rows).installed();
        Files.deleteIfExists(record);
        var result = act("reboot", record);

        assertThat(control.rc()).as("the control: without the broken row the act reaches the exec seam: " + control.err()).isZero();
        assertThat(result.rc()).as(result.out() + result.err()).isEqualTo(83);
        assertThat(result.err()).isEqualTo(refusal(rows, staleAct(token), token));
        assertThat(result.out()).isEmpty();
        assertThat(record).as("no exec").doesNotExist();
    }

    private GateFixture.Result act(String row, Path record) throws Exception {
        var config = """
                     {"self_pid": %d, "owner": "root-as-self", "uid": 0, "sudo_uid": "1001", "exec": "record", "log": "%s", "systemd_run": "/usr/bin/systemd-run", "selftest": null}"""
                .formatted(host.selfPid, record);

        return GateFixture.launch(List.of("python3", "-I", GateActTest.ACT_HARNESS.toString(), host.gate().toString(), dir.toString(), config, row, "--",
                                          "/usr/bin/systemctl", "reboot"));
    }

    /// An act with no `| target:` is no act: the same parse refuses it in every form.
    @Test
    void anActWithNoTarget_isRefusedByTheCheckForm() throws Exception {
        host.write("etc/temper/host-gates.rows", GateFixture.ROWS + "\nid: h-notarget\nkind: read\nact: gate /usr/local/lib/temper-gate/probe\n").installed();
        var result = host.run("--check", "drift-read");

        assertThat(result.rc()).as(result.err()).isEqualTo(83);
        assertThat(result.err()).matches("temper-gate: refuse 83 host-gates\\.rows line \\d+: row h-notarget has an act that is not '<template> \\| target: <predicate>'\n");
    }

    /// The class is asked before a kind's own pattern: a kind added to the table later, with a pattern that takes anything, still refuses every hostile token
    /// (without that, the only guard would be each pattern's own care).
    @Test
    void aKindWithAnAnythingPattern_stillRefusesEveryHostileToken() throws Exception {
        var result = GateFixture.launch(List.of("python3", "-I", GateFixture.HARNESS.resolveSibling("gate_class.py").toString(), GateFixture.GATE.toString()));

        assertThat(result.rc()).as(result.err()).isZero();
        assertThat(result.out()).isEqualTo("""
                                           'ok'=True
                                           'a.b'=True
                                           '-rf'=False
                                           '../x'=False
                                           'a/b'=False
                                           'a b'=False
                                           'a\\tb'=False
                                           'x..y'=False
                                           'a\\x00b'=False
                                           ''=False
                                           """);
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

    // ---- B2 (C-V224-R1 item 3): placeholder values (<T>, <A> uid, <D> digest) as the install act substituted them into the rows ----------

    private static String placeholderAct(String token) {
        return "act: gate /usr/bin/docker " + token + " | target: the host";
    }

    private void assertEveryForm(String token, boolean accepted) throws Exception {
        var rows = GateFixture.ROWS + "\nid: h-ph\nkind: read\n" + placeholderAct(token) + "\n";

        host.write("etc/temper/host-gates.rows", rows).installed();
        var check = host.run("--check", "drift-read");
        var parse = GateFixture.runInstalledWithStdin(rows.getBytes(StandardCharsets.UTF_8), "--parse", "rows");

        if (accepted) {
            assertThat(check.rc()).as(token + ": " + check.err()).isZero();
            assertThat(parse.rc()).as(token + ": " + parse.err()).isZero();
        } else {
            for (var result : List.of(check, parse)) {
                assertThat(result.rc()).as(token + ": " + result.out() + result.err()).isEqualTo(83);
                assertThat(result.err()).as(token).contains("row h-ph has a malformed ").contains(token.length() > 40 ? token.substring(0, 40) : token);
                assertThat(result.out()).isEmpty();
            }
        }
    }

    /// `<T>=../x`, `<T>=-rf`, `<T>="a b"`, a "/", a NUL (a NUL byte is GateStrictTest's printable-ASCII refusal, before any parse): a value the
    /// install act substituted into a `{unit:...}` choice or a template literal, outside the class of its placeholder, is refused by every form
    /// naming the row, never a choice the argv could later equal.
    @ParameterizedTest
    @ValueSource(strings = {"{unit:user@../x.service}", "{unit:user@-rf.service}", "{unit:user@a.service}", "{unit:a.service|user@../x.service}",
                            "{unit:a/b.service}", "{unit:--now}", "{unit:a..b.service}", "{unit:user@1001..service}", "{unit:user@a", "{unit:user@}", "{unit:foo}", "{unit:user@1001.timer}", "{unit:user@01.service}", "{unit:user@10x.service}",
                            "{unit:user@<T>.service}", "{unit:user@<A>.service}", "busybox@sha256:<D>", "/usr/local/lib/temper-gate/../x", "busybox@sha256:zz", "busybox@sha256:../x", "busybox@sha256:0123456789abcdef",
                            "<T>", "<A>", "<D>", "--uid=<T>", "--uid=<A>", "--image=<D>", "x<T>y", "--uid=../x", "--uid=..", "--x=a/../b", "--x=../", "--path=/a/../b"})
    void aPlaceholderValueOutsideItsClass_isRefusedByEveryForm_namingTheRow(String token) throws Exception {
        assertEveryForm(token, false);
    }

    /// The controls: a substituted uid, a substituted digest, and the literals every row has today. A placeholder the install act left
    /// unsubstituted (`<T>`, `<A>`, `<D>`) is no value of its class: it is in the refused list above.
    @ParameterizedTest
    @ValueSource(strings = {"{unit:user@1001.service|user@0.service}", "{unit:temper-tunnel@cloudbb-9.service}",
                            "busybox@sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef", "unix:///var/run/docker.sock",
                            "temper.gate-fixture=1", "--cgroup-parent=system.slice", "/usr/local/lib/temper-gate/alloc", "--uid=temper", "--uid=1001", "--x=a..b", "--x=.hidden"})
    void aPlaceholderValueInItsClass_isAcceptedByEveryForm(String token) throws Exception {
        assertEveryForm(token, true);
    }
}
