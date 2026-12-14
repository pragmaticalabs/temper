package org.pragmatica.temper.v2.ops.install;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;


/// Verifier v347a F1 (CTO ruling): unit ownership is enforced at the WRITE (`put_unit` in temper-install), not only at plan time. The plan of 20-ipfilter.conf cannot render
/// without temper2-pg's address, and the plan ran before the container was up; the write is the one place that sees the file as it is when it is replaced.
class TemperdUnitWriteOwnershipTest {
    static final String FOREIGN = "[Service]\nIPAddressAllow=10.0.0.9\n";

    @TempDir
    Path work;

    private InstallFixture stoppedPg() throws Exception {
        var fx = InstallFixture.forTemperd(work);

        assertThat(fx.temperd(true).rc()).isZero();
        fx.stopContainer("temper2-pg");
        return fx;
    }

    /// (a) temper2-pg stopped at plan time and bigboy's unmarked 20-ipfilter.conf: REFUSE, the file's bytes unchanged (red on 4987b36ef: rc 0 and the file rewritten with the marker).
    @Test
    void anUnmarkedIpfilterWithThePgStoppedIsRefusedAndItsBytesAreUnchanged() throws Exception {
        var fx = stoppedPg();
        var foreign = Files.readString(TemperdUnitMarkerTest.BIGBOY.resolve("20-ipfilter.conf"));

        fx.plant(InstallFixture.IPFILTER, foreign);

        var r = fx.temperd(true);

        assertThat(r.rc()).as(r.out()).isEqualTo(3);
        assertThat(r.out()).contains("without the temper-install marker");
        assertThat(fx.file(InstallFixture.IPFILTER)).isEqualTo(foreign);
    }

    /// (b) the file is absent at plan time and unmarked when the write comes (planted by a wrapped root-io when the container is started, which is act_pg, before act_unit):
    /// REFUSE at the write, the planted bytes unchanged, and no other unit file was written before it.
    @Test
    void anUnmarkedFileAppearingBetweenPlanAndActIsRefusedAtTheWrite() throws Exception {
        var fx = stoppedPg();

        fx.remove(InstallFixture.IPFILTER);

        var unitBefore = TemperdUnitMarkerTest.MARKER + "[Service]\n# an older rendering of ours\n";

        fx.plant(InstallFixture.UNIT, unitBefore);

        fx.wrapRootIo("""
                root=/; prev=""; hit=0
                for a in "$@"; do [ "$prev" = --root ] && root=$a; [ "$a" = start ] && hit=1; prev=$a; done
                if [ $hit = 1 ]; then printf '%%s' '[Service]
                IPAddressAllow=10.0.0.9
                ' > "$root/%s"; fi
                exec "$(dirname "$0")/root-io.real" "$@"
                """.formatted(InstallFixture.IPFILTER));

        var r = fx.temperd(true);

        assertThat(r.out()).as("the plan saw the file absent").containsPattern("plan unit\\s+DO");
        assertThat(r.rc()).as(r.out()).isEqualTo(3);
        assertThat(fx.file(InstallFixture.IPFILTER)).isEqualTo(FOREIGN);
        assertThat(fx.file(InstallFixture.UNIT)).as("<<the check of all three precedes the first write>>").isEqualTo(unitBefore);
    }

    /// (c) a marked file (an older rendering) is replaced with the current one, the pg stopped at plan time.
    @Test
    void aMarkedIpfilterIsStillReplaced() throws Exception {
        var fx = stoppedPg();

        fx.plant(InstallFixture.IPFILTER, TemperdUnitMarkerTest.MARKER + "[Service]\nIPAddressAllow=10.0.0.9\n");

        var r = fx.temperd(true);

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(fx.file(InstallFixture.IPFILTER)).startsWith(TemperdUnitMarkerTest.MARKER).doesNotContain("10.0.0.9");
    }

    /// (d) an absent file is created.
    @Test
    void anAbsentIpfilterIsCreated() throws Exception {
        var fx = stoppedPg();

        fx.remove(InstallFixture.IPFILTER);

        var r = fx.temperd(true);

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(fx.file(InstallFixture.IPFILTER)).startsWith(TemperdUnitMarkerTest.MARKER);
    }
}
