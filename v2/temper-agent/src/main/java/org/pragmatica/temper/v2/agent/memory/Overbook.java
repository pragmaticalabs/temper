package org.pragmatica.temper.v2.agent.memory;

import java.math.BigDecimal;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.parse.Number;
import org.pragmatica.temper.v2.agent.seam.Grammar;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostTable;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.protocol.check.Components;


/// O-1224: how far bookings may pass `H` on a host whose last answer stated a percent, with what the host says at this decision.
/// `free = max(H - book, min(H * percent / 100 - book, MemAvailable - 6 GiB - unstarted))`, never below 0: never less than without a percent,
/// and the part above `H` only into memory that is free now. `unstarted` is what accepted jobs whose unit has not started are booked for, the
/// earlier offers of the same answer among them: they use nothing yet, so `MemAvailable` does not show them. Named limit: a started job that has not
/// grown to its peak is counted by what it uses now; only the percent and the job limit hold for the rest.
/// `busy`: the load leaves no room for more than `H` holds, so nothing goes above `H`; the offers up to `H` are not held back.
/// `paced`: a job was accepted a moment ago (`Overbooking.paced`), so nothing goes above `H` yet, in the same way.
public record Overbook(int percent,
                       Option<Long> available,
                       long unstarted,
                       boolean loaded,
                       boolean busy,
                       boolean paced) {
    /// Memory that overbooking leaves free on the host.
    static final long KEPT_FREE = 6L<< 30;
    /// The largest job the small slot takes (temper#624).
    static final long SLOT = 6L<< 30;
    private static final String MEM_AVAILABLE = "MemAvailable";
    private static final BigDecimal LOAD_PER_THREAD = new BigDecimal("1.3");
    private static final BigDecimal LOAD_PER_THREAD_ABOVE_H = new BigDecimal("0.75");

    public Overbook(int percent, Option<Long> available, long unstarted, boolean loaded, boolean busy, boolean paced) {
        this.percent = percent;
        this.available = available;
        this.unstarted = unstarted;
        this.loaded = loaded;
        this.busy = busy;
        this.paced = paced;
        Components.nonNull(this);
    }

    public static Overbook overbook(int percent,
                                    Option<Long> available,
                                    long unstarted,
                                    boolean loaded,
                                    boolean busy,
                                    boolean paced) {
        return new Overbook(percent, available, unstarted, loaded, busy, paced);
    }

    /// Read now. FER (degrade forward): a `MemAvailable` that cannot be read books up to `H` and no further, and so does a
    /// 1-minute load that cannot be read; neither read stops the poll or the offer (`OverbookedHostTest`).
    public static Overbook read(HostFiles files, int percent, long unstarted, int threads, boolean paced) {
        var load = HostText.read(files, HostPath.LOADAVG).option();

        return overbook(percent,
                        MemInfo.memInfo(files).flatMap(info -> info.field(MEM_AVAILABLE)).option(),
                        unstarted,
                        load.map(table -> loaded(table, threads)).or(false),
                        load.map(table -> busy(table, threads)).or(true),
                        paced);
    }

    long free(long h, long book) {
        return loaded
               ? 0
               : Math.max(0, Math.max(h - book, beyond(h, book)));
    }

    /// Why a budget above `free` is refused: the first bound it fails, in the order load, `H` (one job never gets more), percent, load above `H`,
    /// pace, memory.
    public Bound refusing(long h, long book, long budget) {
        return loaded
               ? Bound.LOAD
               : budget > h || available.isEmpty()
                 ? Bound.H
                 : budget > ceiling(h) - book
                   ? Bound.PERCENT
                   : busy
                     ? Bound.LOAD_ABOVE_H
                     : paced
                       ? Bound.PACE
                       : Bound.MEMORY;
    }

    /// temper#624: what the small slot takes now, `max(0, min(SLOT, h, MemAvailable - 6 GiB - unstarted))`; 0 on a host closed to it (`h`), busy,
    /// paced or without a `MemAvailable` figure. The percent and the 1.3 load bound of overbooking have no part in it.
    public long slotRoom(long h) {
        return h <= 0 || busy || paced
               ? 0
               : available.map(bytes -> Math.max(0,
                                                 Math.min(Math.min(SLOT, h),
                                                          bytes - KEPT_FREE - unstarted)))
                          .or(0L);
    }

    /// Why a budget above `slotRoom` is refused: the first bound it fails, in the order `H`, slot size, load, pace, memory.
    public Bound slotRefusing(long h, long budget) {
        return h <= 0 || budget > h
               ? Bound.H
               : budget > SLOT
                 ? Bound.SLOT_SIZE
                 : busy
                   ? Bound.SLOT_LOAD
                   : paced
                     ? Bound.SLOT_PACE
                     : Bound.MEMORY;
    }

    private long beyond(long h, long book) {
        return available.filter(_ -> !busy && !paced)
                        .map(bytes -> Math.min(ceiling(h) - book,
                                               bytes - KEPT_FREE - unstarted))
                        .or(h - book);
    }

    private long ceiling(long h) {
        return h * percent / 100;
    }

    /// The higher of the 1-minute and the 15-minute load is above 1.3 per hardware thread: the first sees a burst while it runs, the second
    /// keeps a host closed that was busy for long. One figure that cannot be read leaves the other.
    private static boolean loaded(HostTable table, int threads) {
        var limit = limit(LOAD_PER_THREAD, threads);

        return figure(table, Grammar.LOAD_ONE).filter(load -> load.compareTo(limit) > 0)
                     .isPresent() || figure(table, Grammar.LOAD_FIFTEEN).filter(load -> load.compareTo(limit) > 0)
                                           .isPresent();
    }

    /// The higher of the two is not below 0.75 per hardware thread, or the 1-minute figure cannot be read: what is not known to be calm is busy.
    private static boolean busy(HostTable table, int threads) {
        var limit = limit(LOAD_PER_THREAD_ABOVE_H, threads);

        return figure(table, Grammar.LOAD_ONE).filter(load -> load.compareTo(limit) < 0)
                     .isEmpty() || figure(table, Grammar.LOAD_FIFTEEN).filter(load -> load.compareTo(limit) >= 0)
                                         .isPresent();
    }

    private static BigDecimal limit(BigDecimal perThread, int threads) {
        return perThread.multiply(BigDecimal.valueOf(threads));
    }

    private static Option<BigDecimal> figure(HostTable table, String name) {
        return table.word(name)
                    .flatMap(Number::parseBigDecimal)
                    .option();
    }
}
