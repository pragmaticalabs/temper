package org.pragmatica.temper.dist.gate;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;


/// The one strict reader of `host-gates.rows` and `hosts.map` (B1, bigbang-plan section 4; the G3 structural finding: the gate
/// decoded `utf-8, replace`, so a byte the lint never saw could pass the gate): printable ASCII and `\n` only, a final `\n`,
/// no trailing space; `hosts.map` is `<block> <v2 alias> <v2 uid>` per line, a block once. A refusal is 83, before any
/// condition is evaluated. `--parse` prints what the one reader parsed.
///
/// Mutations: the byte rule dropped or widened (each of [#aByteOutsideThePrintableAscii_is83]); the trailing-space rule dropped
/// ([#aTrailingSpace_is83]); the final-newline rule dropped ([#aMissingFinalNewline_is83]); the duplicate-block rule dropped
/// ([#aDuplicateBlock_is83]); a field rule dropped ([#aMalformedHostsMapLine_is83]); `--parse` reading a different path than
/// `--check` ([#parse_printsTheRowsAndTheHostsMapTheCheckFormReads]).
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
                "host-gates.rows,LATIN1", "host-gates.rows,US", "hosts.map,US", "hosts.map,CR", "hosts.map,NEL", "hosts.map,LS", "hosts.map,TAB",
                "hosts.map,NUL", "hosts.map,DEL", "hosts.map,NBSP", "hosts.map,E-ACUTE", "hosts.map,LATIN1"})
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
        var base = file.equals("hosts.map")
                   ? "cloudbb-10 cloudbb-10-temper temper"
                   : "# fixture rows\n\nid: reboot\nkind: reaching\nact: gate /usr/bin/systemctl reboot | target: the host";
        var out = new java.io.ByteArrayOutputStream();

        out.writeBytes(bytes(base));
        out.writeBytes(inject);
        out.writeBytes(bytes("\n"));
        var result = checkWith(file, out.toByteArray());

        assertThat(result.rc()).as(file + " " + which).isEqualTo(83);
        assertThat(result.err()).contains(file + " holds a byte outside printable ASCII");
        assertThat(result.out()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"host-gates.rows", "hosts.map"})
    void aTrailingSpace_is83(String file) throws Exception {
        var text = file.equals("hosts.map")
                   ? "cloudbb-10 cloudbb-10-temper temper \n"
                   : GateFixture.ROWS.replace("kind: reaching\n", "kind: reaching \n");
        var result = checkWith(file, bytes(text));

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains(file + " has a trailing space");
    }

    @ParameterizedTest
    @ValueSource(strings = {"host-gates.rows", "hosts.map"})
    void aMissingFinalNewline_is83(String file) throws Exception {
        var text = file.equals("hosts.map")
                   ? GateFixture.HOSTS_MAP
                   : GateFixture.ROWS;
        var result = checkWith(file, bytes(text.substring(0, text.length() - 1)));

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains(file + " does not end with a newline");
    }

    @Test
    void aDuplicateBlock_is83() throws Exception {
        var result = checkWith("hosts.map", bytes("cloudbb-10 a-temper temper\nbigboy b-temper temper\ncloudbb-10 c-temper temper\n"));

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("hosts.map repeats block cloudbb-10");
    }

    @ParameterizedTest
    @ValueSource(strings = {"cloudbb-10 | cloudbb-10-temper temper", "cloudbb-10 cloudbb-10-temper",
                            "cloudbb-10 cloudbb-10-temper temper extra", "cloudbb-10  cloudbb-10-temper temper",
                            "cloudbb-10 cloudbb-10-temper te per", "cloudbb-10 cloudbb/10 temper", "cloudbb-10 cloudbb-10-temper t;mper",
                            " cloudbb-10 cloudbb-10-temper temper", "", "# a comment", "c|oudbb cloudbb-10-temper temper",
                            "-cloudbb cloudbb-10-temper temper", "cloudbb-10 -alias temper", "cloudbb-10 cloudbb-10-temper -temper"})
    void aMalformedHostsMapLine_is83(String line) throws Exception {
        var result = checkWith("hosts.map", bytes(line + "\n"));

        assertThat(result.rc()).as("'" + line + "'").isEqualTo(83);
        assertThat(result.err()).contains("hosts.map line 1 is not '<block> <v2 alias> <v2 uid>'");
    }

    @Test
    void anEmptyHostsMap_is83() throws Exception {
        var result = checkWith("hosts.map", new byte[0]);

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("hosts.map holds no block");
    }

    @Test
    void everyPrintableAsciiByte_isAccepted() throws Exception {
        var all = new StringBuilder("# ");

        for (var c = 0x20; c <= 0x7e; c++) all.append((char) c);
        var result = checkWith("host-gates.rows", bytes(GateFixture.ROWS + all + "\n"));

        assertThat(result.rc()).isZero();
    }

    @Test
    void theStrictReaderDoesNotTouchStanding() throws Exception {
        host.standing("# a note with a tab\t and é\n").installed();

        assertThat(host.run("--check", "reboot").rc()).isZero();
    }

    @Test
    void parse_printsTheRowsAndTheHostsMapTheCheckFormReads() throws Exception {
        host.writeBytes("etc/temper/hosts.map", bytes("bigboy bigboy-temper temper\ncloudbb-10 cloudbb-10-temper temper\n")).installed();
        var result = host.run("--parse");

        assertThat(result.rc()).isZero();
        assertThat(result.out()).isEqualTo("""
                                           host bigboy bigboy-temper temper
                                           host cloudbb-10 cloudbb-10-temper temper
                                           row reboot reaching 1
                                           row login-cap-oom reaching 1
                                           row C7 reaching 2
                                           row system-cap-oom reaching 1
                                           row seed-host capped 1
                                           row C1 confined 0
                                           row drift-read read 1
                                           """);
    }

    @ParameterizedTest
    @ValueSource(strings = {"host-gates.rows", "hosts.map"})
    void parse_refusesWhatCheckRefuses_withNoOutput(String file) throws Exception {
        var bad = file.equals("hosts.map")
                  ? "cloudbb-10 | cloudbb-10-temper temper\n"
                  : GateFixture.ROWS + "id: x\r\n";
        var result = checkWith(file, bytes(bad));
        var parse = host.run("--parse");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(parse.rc()).isEqualTo(83);
        assertThat(parse.out()).isEmpty();
    }

    @Test
    void parse_readsTheInstalledFilesOnly_aDriftedOneIs83() throws Exception {
        host.installed();
        host.writeBytes("etc/temper/hosts.map", bytes("bigboy bigboy-temper temper\n"));
        var result = host.run("--parse");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("hosts.map differs from the ledger's last line");
    }

    @ParameterizedTest
    @ValueSource(strings = {"--parse x", "--parse --check", "--parse hosts.map", "--check reboot --parse"})
    void parse_takesNoArgument(String line) throws Exception {
        var result = GateFixture.runInstalled(line.split(" "));

        assertThat(result.rc()).isEqualTo(64);
        assertThat(result.err()).startsWith("temper-gate: refuse 64 usage");
    }
}
