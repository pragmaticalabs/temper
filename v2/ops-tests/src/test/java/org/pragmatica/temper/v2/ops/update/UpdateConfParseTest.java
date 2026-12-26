package org.pragmatica.temper.v2.ops.update;

import org.pragmatica.temper.v2.ops.HermeticProcess;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/// Enforcer CONF-VALUES (conf_parsed): the values of `update.conf` go through the REAL `temper-provision` parse(), not the fixture's stand-in (which refuses only a literal BAD).
class UpdateConfParseTest {
    @TempDir
    Path tmp;

    static final Path PROVISION = UpdateFixture.OPS.resolve("provision").resolve("temper-provision");
    static final Path HARNESS = Path.of("src", "test", "resources", "update", "parse_harness.py").toAbsolutePath();

    String verdict(String extraConf) throws Exception {
        var fx = new UpdateFixture(tmp, false);
        var checkout = fx.root.resolve("var/lib/temper-update/work/run-x/root-src/ops/v2/provision");

        Files.createDirectories(checkout);
        Files.copy(PROVISION, checkout.resolve("temper-provision"));
        fx.trustState();
        Files.writeString(fx.root.resolve("etc/temper/update.conf"), Files.readString(fx.root.resolve("etc/temper/update.conf")) + extraConf);

        var p = HermeticProcess.start(HermeticProcess.builder(List.of("/usr/bin/python3", "-I", HARNESS.toString(), UpdateFixture.SCRIPT.toString(), fx.dir.resolve("seam.json").toString(), fx.main())).redirectErrorStream(true));
        var out = new String(p.getInputStream().readAllBytes());

        assertThat(p.waitFor(60, TimeUnit.SECONDS)).as("<<harness finished>> %s", out).isTrue();
        return out.trim().lines().reduce((first, last) -> last).orElse("");
    }

    @ParameterizedTest
    @ValueSource(strings = {"through stage-1\n", "tunnel-key /etc/temper/tunnel.pub\nmove 1\n", ""})
    void valuesTheRealParserAcceptsAreAccepted(String extra) throws Exception {
        assertThat(verdict(extra)).as("<<accepted: %s>>", extra).isEqualTo("ACCEPTED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"through -bad\n", "exception not-a-row\n", "admin root\n", "admin temper\n"})
    void valuesTheRealParserRefusesAreRefusedHere(String extra) throws Exception {
        assertThat(verdict(extra)).as("<<refused: %s>>", extra).startsWith("REFUSED").contains("argument parser");
    }
}
