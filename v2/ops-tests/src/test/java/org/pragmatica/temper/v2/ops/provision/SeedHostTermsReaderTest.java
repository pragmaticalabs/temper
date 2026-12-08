package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;


/// C-V284-R1 item 1: seed-host reads the terms file and the live MemTotal ONLY through temper-terms (the one reader), so it refuses and accepts exactly what temper-terms does:
/// arc_cap = 0 (ruled on a host without ZFS), a live MemTotal below the file's (memtotal-drop, before any write), and a term outside the seven it needs.
class SeedHostTermsReaderTest {
    @TempDir
    Path work;

    SeedHostFixture fx;

    @BeforeEach
    void setUp() throws Exception {
        fx = new SeedHostFixture(work);
    }

    @AfterEach
    void tearDown() throws Exception {
        fx.relax();
    }

    @Test
    void anArcCapOfZeroIsAcceptedOnAHostWithoutZfs() throws Exception {
        fx.terms(Map.of("arc_cap", "0"));

        var out = fx.apply();

        assertThat(out.rc()).as(out.out()).isZero();
    }

    @Test
    void aLiveMemTotalBelowTheFilesIsRefusedAsMemtotalDropBeforeAnyWrite() throws Exception {
        fx.writeMeminfo(SeedHostFixture.MEMTOTAL - 1024);

        var before = fx.snapshot();
        var out = fx.apply();

        assertThat(out.out()).contains("memtotal-drop");
        fx.assertRefused(out, before);
    }

    @Test
    void aLiveMemTotalEqualToTheFilesIsAccepted() throws Exception {
        fx.writeMeminfo(SeedHostFixture.MEMTOTAL);

        assertThat(fx.apply().rc()).isZero();
    }

    @Test
    void aTermOutsideTheSevenSeedHostNeedsIsRefusedAsTemperTermsRefusesIt() throws Exception {
        for (var term : new String[] {"A", "disk_floor"}) {
            fx.terms(Map.of(term, "-"));

            var before = fx.snapshot();
            var out = fx.apply();

            assertThat(out.out()).as(term + " absent").contains("terms-schema");
            fx.assertRefused(out, before);
            fx.terms(Map.of(term, "{value = 1}"));
            before = fx.snapshot();

            var noProvisional = fx.apply();

            assertThat(noProvisional.out()).as(term + " without provisional").contains("terms-schema");
            fx.assertRefused(noProvisional, before);
            fx.terms(Map.of());
        }
    }

    @Test
    void seedHostHoldsNoTermsParserAndNoMeminfoReaderOfItsOwn() throws Exception {
        var text = Files.readString(SeedHostFixture.SCRIPT);

        assertThat(text).as("seed-host parses terms with tomllib").doesNotContain("tomllib");
        assertThat(text).as("seed-host opens the live memory file itself").doesNotContainPattern("(open|read_bytes)\\([^)\\n]*meminfo");

        var out = fx.apply();

        assertThat(out.rc()).as(out.out()).isZero();
        assertThat(fx.rioLog()).as("seed-host read the live memory file through root-io").doesNotContainPattern("(?m)^read [^\\n]*meminfo");
    }
}
