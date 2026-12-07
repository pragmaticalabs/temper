package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;


/// C-OOMD-NO-IS-INVALID (FI22): systemd-oomd never acts on uid temper's user manager. `ManagedOOMMemoryPressure=no` is not a systemd value and is ignored, so the manager would
/// inherit `kill` from the user@.service.d row of the oomd drop-ins; `=auto` in the more specific, later 90-temper.conf replaces it. The fixture's `systemctl show` resolves the
/// effective value as systemd 255 does (an invalid value is ignored), and the first test pins that instrument.
class SeedHostOomdTest {
    private static final String ROW_1 = "etc/systemd/system/user@.service.d/10-oomd.conf";
    private static final String TEMPER_DROPIN = "etc/systemd/system/user@1001.service.d/90-temper.conf";

    @TempDir
    Path work;

    SeedHostFixture fx;

    @BeforeEach
    void setUp() throws Exception {
        fx = new SeedHostFixture(work);
        fx.plant(ROW_1, "[Service]\nManagedOOMMemoryPressure=kill\n");
    }

    @AfterEach
    void tearDown() throws Exception {
        fx.relax();
    }

    private String effective() throws Exception {
        fx.tighten();

        var out = SeedHostFixture.run(List.of(fx.tools.resolve("systemctl").toString(), "show", "-p", "ManagedOOMMemoryPressure", "--value", "user@1001.service"));

        assertThat(out.rc()).as(out.out()).isZero();

        return out.out().trim();
    }

    @Test
    void theFakeResolvesTheEffectiveValueAsSystemdDoes() throws Exception {
        assertThat(effective()).as("the oomd row alone").isEqualTo("kill");

        fx.plant(TEMPER_DROPIN, "[Service]\nManagedOOMMemoryPressure=no\n");
        assertThat(effective()).as("`no` is invalid and ignored: kill stays").isEqualTo("kill");

        fx.plant(TEMPER_DROPIN, "[Service]\nManagedOOMMemoryPressure=auto\n");
        assertThat(effective()).as("auto in the later, more specific drop-in replaces kill").isEqualTo("auto");
    }

    @Test
    void theUserManagersEffectiveValueIsAutoWithTheOomdRowPresent() throws Exception {
        assertThat(fx.apply().rc()).isZero();
        assertThat(effective()).isEqualTo("auto");
    }

    @Test
    void theDropInSaysAutoAndNeverNo() throws Exception {
        assertThat(fx.apply().rc()).isZero();

        var text = Files.readString(fx.root.resolve(TEMPER_DROPIN));

        assertThat(text).contains("ManagedOOMMemoryPressure=auto").doesNotContain("=no");
    }
}
