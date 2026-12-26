package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.memory.Bound;
import org.pragmatica.temper.v2.agent.memory.Headroom;
import org.pragmatica.temper.v2.agent.memory.Overbook;
import org.pragmatica.temper.v2.protocol.check.Components;

import static org.pragmatica.lang.Option.none;


/// The agent's bound at one decision (D761-762): `H = Q - A - pinned_residue`, the book's sum, and on an overbooked host what it may book
/// beyond `H`. The poll reports `free` and `pinned_residue`; the offer check compares against the same values.
/// `book` is the ordinary jobs' sum and `slotted` the small slot's (temper#624); `slot` is the host's reading for the slot, present only
/// while the switch is on.
public record Standing(long h,
                       long residue,
                       long book,
                       Option<Overbook> overbook,
                       long slotted,
                       Option<Overbook> slot) {
    public Standing(long h, long residue, long book, Option<Overbook> overbook, long slotted, Option<Overbook> slot) {
        this.h = h;
        this.residue = residue;
        this.book = book;
        this.overbook = overbook;
        this.slotted = slotted;
        this.slot = slot;
        Components.nonNull(this);
    }

    public static Standing standing(long h, long residue, long book) {
        return new Standing(h, residue, book, none(), 0, none());
    }

    public Standing withOverbook(Option<Overbook> stated) {
        return new Standing(h, residue, book, stated, slotted, slot);
    }

    public Standing withSlot(long taken, Option<Overbook> reading) {
        return new Standing(h, residue, book, overbook, taken, reading);
    }

    /// The largest budget the small slot takes now under `bound`; 0 while it is switched off.
    public long slotRoom(long bound) {
        return slot.map(reading -> reading.slotRoom(bound))
                   .or(0L);
    }

    /// Why the small slot does not take `budget` under `bound`.
    public Bound slotRefusing(long bound, long budget) {
        return slot.map(reading -> reading.slotRefusing(bound, budget))
                   .or(Bound.SLOT_OFF);
    }

    /// What may still be booked under `bound`: `H`, or what a guard or the controller's override leaves of it.
    public long free(long bound) {
        return Headroom.free(bound, book, overbook);
    }
}
