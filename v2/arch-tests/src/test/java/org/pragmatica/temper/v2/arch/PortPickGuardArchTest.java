package org.pragmatica.temper.v2.arch;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// #432 on the real tree (rule and failure inputs: `PortPickGuard`, `PortPickGuardTest`): no test source picks a port by release-then-use.
class PortPickGuardArchTest {
    private static Path repo() {
        return Path.of("").toAbsolutePath().getParent().getParent();
    }

    @Test
    void noTestSourcePicksAPortByBindingZeroOutsideTheHelper() throws IOException {
        var offenders = PortPickGuard.violationsUnder(repo());

        assertThat(offenders).as("test sources that bind port 0 themselves (use PortAcquisition in ops-tests or UnlistenedPort in temper-cli): %s", offenders).isEmpty();
    }

    /// Instrument check: the scan reaches the sites #432 named, in v2 and in ops/v2, and the allowed files still exist. A moved directory would make the rule above vacuously green.
    @Test
    void theScan_reachesTheNamedSitesAndTheAllowedFiles() throws IOException {
        var seen = PortPickGuard.testSources(repo()).stream().map(f -> repo().relativize(f).toString()).toList();

        assertThat(seen).anyMatch(f -> f.endsWith("provision/TunnelSshdTest.java"))
                        .anyMatch(f -> f.endsWith("adapter/ControllerClientTest.java"))
                        .containsAll(PortPickGuard.ALLOWED);
    }

    /// The soak fixture's listener is allowed only while it is held for the JVM's life.
    @Test
    void theSoakFixtureListener_isHeldInAStaticField() throws IOException {
        assertThat(PortPickGuard.holdsItStatically(Files.readString(repo().resolve(PortPickGuard.SOAK)))).isTrue();
    }
}
