package org.pragmatica.temper.v2.ops.install;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;


/// The ownership rule of temper-tunnel@.service (CTO ruling 2026-12-13, the same `file_state` as temperd's units): ours iff root-owned, one link and the managed-by marker
/// is the first line; ours is replaced, the exact current rendering is SKIP, an unmarked file is foreign and REFUSEd with nothing written.
class TunnelUnitMarkerTest {
    @TempDir
    Path work;

    private TunnelFixture installed() throws Exception {
        var fx = new TunnelFixture(work);
        var r = fx.tunnel(true, "cloudbb-9", TunnelFixture.HOSTKEY);

        assertThat(r.rc()).as("<<the first install>> %s", r.out()).isZero();
        return fx;
    }

    @Test
    void theTemplateStartsWithTheMarkerLine() throws Exception {
        assertThat(installed().file(TunnelFixture.UNIT)).startsWith(TemperdUnitMarkerTest.MARKER);
    }

    /// (a) an older marked rendering of the template is ours: replaced by the current rendering, and the template change reloads systemd.
    @Test
    void anOlderMarkedTemplateIsReplacedByTheCurrentRendering() throws Exception {
        var fx = installed();
        var current = fx.file(TunnelFixture.UNIT);

        fx.write(TunnelFixture.UNIT, TemperdUnitMarkerTest.MARKER + "[Service]\nExecStart=/usr/bin/ssh -N temper@%i\n", "rw-r--r--");

        var mark = fx.traceText().length();
        var r = fx.tunnel(true, "cloudbb-9", TunnelFixture.HOSTKEY);

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(r.out()).containsPattern("plan unit\\s+DO");
        assertThat(fx.file(TunnelFixture.UNIT)).isEqualTo(current);
        assertThat(fx.traceText().substring(mark)).contains("daemon-reload");
    }

    /// (b) the current rendering without its marker (what temper-install wrote before the marker) is foreign: REFUSE, the host byte-identical.
    @Test
    void anUnmarkedTemplateIsRefusedAndNothingIsWritten() throws Exception {
        var fx = installed();

        fx.write(TunnelFixture.UNIT, fx.file(TunnelFixture.UNIT).substring(TemperdUnitMarkerTest.MARKER.length()), "rw-r--r--");

        var before = fx.snapshot();
        var r = fx.tunnel(true, "cloudbb-9", TunnelFixture.HOSTKEY);

        assertThat(r.rc()).as(r.out()).isEqualTo(3);
        assertThat(r.out()).containsPattern("plan unit\\s+REFUSE").contains("without the temper-install marker").contains("nothing was written");
        assertThat(fx.snapshot()).isEqualTo(before);
    }

    /// (e) the exact current rendering is SKIP.
    @Test
    void theExactCurrentTemplateIsSkipped() throws Exception {
        var fx = installed();
        var before = fx.snapshot();
        var r = fx.tunnel(true, "cloudbb-9", TunnelFixture.HOSTKEY);

        assertThat(r.rc()).as(r.out()).isZero();
        assertThat(r.out()).containsPattern("plan unit\\s+SKIP");
        assertThat(fx.snapshot()).isEqualTo(before);
    }
}
