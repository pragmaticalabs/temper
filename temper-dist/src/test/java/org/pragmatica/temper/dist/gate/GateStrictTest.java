package org.pragmatica.temper.dist.gate;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;


/// The one strict reader of `host-gates.rows` (B1, bigbang-plan section 4; the G3 structural finding: the gate
/// decoded `utf-8, replace`, so a byte the lint never saw could pass the gate): printable ASCII and `\n` only, a final `\n`,
/// no trailing space. A refusal is 83, before any
/// condition is evaluated. `--parse rows` prints what the one reader parsed (GateTotalTest).
///
/// Mutations: the byte rule dropped or widened (each of [#aByteOutsideThePrintableAscii_is83]); the trailing-space rule dropped
/// ([#aTrailingSpace_is83]); the final-newline rule dropped ([#aMissingFinalNewline_is83]); the `--parse` token set widened past `rows` ([#parse_anUnknownToken_hosts_is83_beforeStdinIsRead]).
class GateStrictTest {
    @TempDir
    Path dir;

    GateFixture host;

    @BeforeEach
    void quietHost() throws Exception {
        host = new GateFixture(dir).process(1, 0, 0, "/init.scope", "systemd", 5000);
    }

    private GateFixture.Result checkWith(String file, byte[] bytes) throws Exception {
        host.writeBytes("etc/temper/" + file, bytes).installed();

        return host.run("--check", "reboot");
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @ParameterizedTest
    @CsvSource({"host-gates.rows,CR", "host-gates.rows,NEL", "host-gates.rows,LS", "host-gates.rows,TAB",
                "host-gates.rows,NUL", "host-gates.rows,DEL", "host-gates.rows,NBSP", "host-gates.rows,E-ACUTE",
                "host-gates.rows,LATIN1", "host-gates.rows,US"})
    void aByteOutsideThePrintableAscii_is83(String file, String which) throws Exception {
        var inject = switch (which) {
            case "CR" -> "\r".getBytes(StandardCharsets.ISO_8859_1);
            case "NEL" -> bytes("\u0085");
            case "LS" -> bytes(" ");
            case "TAB" -> new byte[]{'\t'};
            case "NUL" -> new byte[]{0};
            case "DEL" -> new byte[]{0x7f};
            case "US" -> new byte[]{0x1f};
            case "NBSP" -> bytes(" ");
            case "E-ACUTE" -> bytes("é");
            default -> new byte[]{(byte) 0xe9};
        };
        var base = "# fixture rows\n\nid: reboot\nkind: reaching\nact: gate /usr/bin/systemctl reboot | target: the host";
        var out = new java.io.ByteArrayOutputStream();

        out.writeBytes(bytes(base));
        out.writeBytes(inject);
        out.writeBytes(bytes("\n"));
        var result = checkWith(file, out.toByteArray());

        assertThat(result.rc()).as(file + " " + which).isEqualTo(83);
        assertThat(result.err()).contains(file + " holds a byte outside printable ASCII");
        assertThat(result.out()).isEmpty();
    }

    @Test
    void aTrailingSpace_is83() throws Exception {
        var result = checkWith("host-gates.rows", bytes(GateFixture.ROWS.replace("kind: reaching\n", "kind: reaching \n")));

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("host-gates.rows has a trailing space");
    }

    @Test
    void aMissingFinalNewline_is83() throws Exception {
        var result = checkWith("host-gates.rows", bytes(GateFixture.ROWS.substring(0, GateFixture.ROWS.length() - 1)));

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("host-gates.rows does not end with a newline");
    }

    @Test
    void everyPrintableAsciiByte_isAccepted() throws Exception {
        var all = new StringBuilder("# ");

        for (var c = 0x20; c <= 0x7e; c++) all.append((char) c);
        var result = checkWith("host-gates.rows", bytes(GateFixture.ROWS + all + "\n"));

        assertThat(result.rc()).isZero();
    }

    /// C-GATE-PARSE's token form (delta-134 R2): the token set is {rows}; any other token, `hosts` included, is 83 before a byte
    /// of stdin is read. Arm 1 hands the gate a valid hosts.map on stdin: a gate that accepts the token parses it and exits 0.
    /// Arm 2 leaves stdin open and never closed: a gate that reads it blocks until the timeout. The control is `--parse rows`.
    @Test
    @Timeout(30)
    void parse_anUnknownToken_hosts_is83_beforeStdinIsRead() throws Exception {
        var hosts = GateFixture.runInstalledWithStdin(bytes("bigboy bigboy-temper temper\n"), "--parse", "hosts");

        assertThat(hosts.rc()).as(hosts.err()).isEqualTo(83);
        assertThat(hosts.out()).isEmpty();
        assertThat(hosts.err()).contains("--parse takes one of: rows (the bytes on stdin)");
        assertThat(GateFixture.runInstalledWithStdin(null, "--parse", "hosts").rc()).isEqualTo(83);

        var rows = GateFixture.runInstalledWithStdin(bytes(GateFixture.ROWS), "--parse", "rows");

        assertThat(rows.rc()).as(rows.err()).isZero();
        assertThat(rows.out()).startsWith("row reboot reaching 1\n").contains("row drift-read read 1\n");
    }
}
