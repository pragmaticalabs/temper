package org.pragmatica.temper.v2.agent.adapter;

import java.util.concurrent.atomic.AtomicBoolean;

import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.guard.GuardReading;

import static org.pragmatica.lang.Unit.unit;


/// C-T513 condition 3: a pinned probe image missing from the host is a HOST fault, not a verdict of every ticket. While the gate is closed the host reads `H=0` (the ARC and reserve
/// guards' way, `GuardReading.headroomZero`): the poll reports no capacity so the controller offers nothing, and an offer that still arrives is refused `over-headroom` (host-level: the row
/// returns to `WAITING`), so no ticket starts, is probed or seals `LOST(docker-probe-infra)` for want of an image. The one alarm is the puller's (`ImagePuller.STEP`, listed in every poll until the images
/// are there); the gate adds none. The gate is closed from the start (`pending`: a host never offers before its first complete pass of the puller) and `ImagePuller` opens it when an
/// attempt finds every image present and closes it again when an attempt cannot make one present (an image pruned later). `open` is the gate of a host that keeps no images (a seam without the puller):
/// never closed. Thread-safe: the puller's thread writes, the poll's reads.
public final class ImageGate {
    private final AtomicBoolean missing;

    private ImageGate(boolean missing) {
        this.missing = new AtomicBoolean(missing);
    }

    /// A gate that is closed until the puller's first complete pass.
    public static ImageGate pending() {
        return new ImageGate(true);
    }

    /// A gate of a host that keeps no images: never closed.
    public static ImageGate unguarded() {
        return new ImageGate(false);
    }

    public Unit present() {
        missing.set(false);

        return unit();
    }

    public Unit absent() {
        missing.set(true);

        return unit();
    }

    /// The reading the poll and the offers see: `H=0` while an image is missing.
    public GuardReading applied(GuardReading reading) {
        return missing.get()
               ? GuardReading.guardReading(reading.reserveUsed(),
                                           reading.diskFree(),
                                           true,
                                           reading.refusesOffers(),
                                           reading.alarms())
               : reading;
    }
}
