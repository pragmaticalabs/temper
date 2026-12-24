package org.pragmatica.temper.v2.agent.memory;

import java.math.BigDecimal;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.parse.Number;
import org.pragmatica.temper.v2.agent.seam.Grammar;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.protocol.check.Components;


/// O-1224: how far bookings may pass `H` on a host whose last answer stated a percent, with what the host says at this decision.
/// `free = max(H - book, min(H * percent / 100 - book, MemAvailable - 6 GiB - unstarted))`, never below 0: never less than without a percent,
/// and the part above `H` only into memory that is free now. `unstarted` is what accepted jobs whose unit has not started are booked for, the
/// earlier offers of the same answer among them: they use nothing yet, so `MemAvailable` does not show them. Named limit: a started job that has not
/// grown to its peak is counted by what it uses now; only the percent and the job limit hold for the rest.
public record Overbook(int percent, Option<Long> available, long unstarted, boolean loaded) {
    /// Memory that overbooking leaves free on the host.
    static final long KEPT_FREE = 6L<< 30;
    private static final String MEM_AVAILABLE = "MemAvailable";
    private static final BigDecimal LOAD_PER_THREAD = new BigDecimal("1.3");

    public Overbook(int percent, Option<Long> available, long unstarted, boolean loaded) {
        this.percent = percent;
        this.available = available;
        this.unstarted = unstarted;
        this.loaded = loaded;
        Components.nonNull(this);
    }

    public static Overbook overbook(int percent, Option<Long> available, long unstarted, boolean loaded) {
        return new Overbook(percent, available, unstarted, loaded);
    }

    /// Read now. FER (degrade forward): a `MemAvailable` that cannot be read books up to `H` and no further, and a load that cannot be read
    /// refuses nothing; neither read stops the poll or the offer (`OverbookedHostTest`).
    public static Overbook read(HostFiles files, int percent, long unstarted, int threads) {
        return overbook(percent,
                        MemInfo.memInfo(files).flatMap(info -> info.field(MEM_AVAILABLE)).option(),
                        unstarted,
                        loaded(files, threads));
    }

    long free(long h, long book) {
        return loaded
               ? 0
               : Math.max(0, Math.max(h - book, beyond(h, book)));
    }

    /// Why a budget above `free` is refused: the first bound it fails, in the order load, `H` (one job never gets more), percent, memory.
    public Bound refusing(long h, long book, long budget) {
        return loaded
               ? Bound.LOAD
               : budget > h || available.isEmpty()
                 ? Bound.H
                 : budget > ceiling(h) - book
                   ? Bound.PERCENT
                   : Bound.MEMORY;
    }

    private long beyond(long h, long book) {
        return available.map(bytes -> Math.min(ceiling(h) - book,
                                               bytes - KEPT_FREE - unstarted))
                        .or(h - book);
    }

    private long ceiling(long h) {
        return h * percent / 100;
    }

    /// The 15-minute load is above 1.3 per hardware thread.
    private static boolean loaded(HostFiles files, int threads) {
        return HostText.read(files, HostPath.LOADAVG)
                       .flatMap(table -> table.word(Grammar.LOAD_FIFTEEN))
                       .flatMap(Number::parseBigDecimal)
                       .map(load -> load.compareTo(LOAD_PER_THREAD.multiply(BigDecimal.valueOf(threads))) > 0)
                       .or(false);
    }
}
