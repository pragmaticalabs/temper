package org.pragmatica.temper.dist;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// `ops/mac/v1-route-line-gen.sh` (temper v2 S0A, CTO C-R10-PRECOND-2 part A): the owner's close line is never a bare route close.
/// Until r11 lands the generator emits no close line at all and refuses with a message naming r11; a check line still generates.
/// Every refusal plant asserts the exit code, the refusal text AND that stdout carries no line (nothing for the owner to paste).
/// One check per mutant: the close refusal (NOCLOSE), the argument count (ARGS), the verb allowlist (VERBS), the host charset (HOST).
class V1RouteLineGenTest {
    private static final Path GEN = Path.of("..", "ops", "mac", "v1-route-line-gen.sh").toAbsolutePath().normalize();
    private static final Pattern ROUTE_CLOSE = Pattern.compile("v1-admin-route\\S*\\s+close");

    private static BbFixtures.Outcome gen(Map<String, String> env, String... args) throws Exception {
        var cmd = new java.util.ArrayList<String>(List.of("bash", GEN.toString()));
        cmd.addAll(List.of(args));

        return BbFixtures.run(cmd, env, null, null);
    }

    @Test
    void closeRequestRefusesNamingR11AndEmitsNothing() throws Exception {
        for (var h : List.of("cloudbb-9", "cloudbb-10", "bigboy")) {
            var r = gen(Map.of(), "close", h);

            assertThat(r.rc()).as("close " + h).isEqualTo(3);
            assertThat(r.stderr()).contains("REFUSED").contains("r11");
            assertThat(r.stdout()).as("no line to paste for close " + h).isEmpty();
        }
    }

    @Test
    void closeWithTrailingArgsOrBadHostStillRefusesAsClose() throws Exception {
        var r = gen(Map.of(), "close", "cloudbb-9", "--deadman", "600");

        assertThat(r.rc()).isEqualTo(3);
        assertThat(r.stderr()).contains("r11");
        assertThat(r.stdout()).isEmpty();

        var bad = gen(Map.of(), "close", "a;b");

        assertThat(bad.rc()).isEqualTo(3);
        assertThat(bad.stdout()).isEmpty();
    }

    /// L-5: the generator takes exactly a verb and a host; `check cloudbb-10 close --deadman 5` is a usage error and prints no line.
    @Test
    void checkWithExtraArgumentsIsAUsageErrorAndEmitsNothing() throws Exception {
        var r = gen(Map.of(), "check", "cloudbb-10", "close", "--deadman", "5");

        assertThat(r.rc()).isEqualTo(2);
        assertThat(r.stdout()).as("no line to paste").isEmpty();
        assertThat(gen(Map.of(), "check", "cloudbb-10", "").rc()).as("an empty extra argument is still an extra argument").isEqualTo(2);
    }

    @Test
    void checkLineStillGenerates() throws Exception {
        var r = gen(Map.of(), "check", "cloudbb-9");

        assertThat(r.rc()).isZero();
        assertThat(r.stdout()).isEqualTo("v1-admin-route.sh check cloudbb-9\n");

        var routed = gen(Map.of("V1_ADMIN_ROUTE", "/opt/my route/v1-admin-route.sh"), "check", "bigboy");

        assertThat(routed.rc()).isZero();
        assertThat(routed.stdout()).isEqualTo("/opt/my\\ route/v1-admin-route.sh check bigboy\n");
    }

    @Test
    void anyOtherVerbIsUsageAndEmitsNothing() throws Exception {
        for (var verb : List.of("argv", "reopen", "check;close", "", "CHECK", "closed")) {
            var r = gen(Map.of(), verb, "cloudbb-9");

            assertThat(r.rc()).as("verb '" + verb + "'").isEqualTo(2);
            assertThat(r.stdout()).isEmpty();
        }
    }

    @Test
    void badHostIsUsageAndEmitsNothing() throws Exception {
        for (var h : List.of("", "-x", "a b", "a;close b", "A", "h$(id)", "a/b")) {
            var r = gen(Map.of(), "check", h);

            assertThat(r.rc()).as("host '" + h + "'").isEqualTo(2);
            assertThat(r.stdout()).isEmpty();
        }
    }

    @Test
    void noRequestEverEmitsABareRouteClose() throws Exception {
        for (var verb : List.of("check", "close", "argv", "reopen", "", "close ")) {
            for (var h : List.of("cloudbb-9", "close", "", "x y")) {
                var r = gen(Map.of(), verb, h);

                assertThat(ROUTE_CLOSE.matcher(r.stdout()).find()).as(verb + " " + h + " -> " + r.stdout()).isFalse();
            }
        }
    }
}
