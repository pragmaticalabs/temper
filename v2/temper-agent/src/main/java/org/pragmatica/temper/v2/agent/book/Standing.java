package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.memory.Headroom;
import org.pragmatica.temper.v2.agent.memory.Overbook;
import org.pragmatica.temper.v2.protocol.check.Components;

import static org.pragmatica.lang.Option.none;


/// The agent's bound at one decision (D761-762): `H = Q - A - pinned_residue`, the book's sum, and on an overbooked host what it may book
/// beyond `H`. The poll reports `free` and `pinned_residue`; the offer check compares against the same values.
public record Standing(long h, long residue, long book, Option<Overbook> overbook) {
    public Standing(long h, long residue, long book, Option<Overbook> overbook) {
        this.h = h;
        this.residue = residue;
        this.book = book;
        this.overbook = overbook;
        Components.nonNull(this);
    }

    public static Standing standing(long h, long residue, long book) {
        return new Standing(h, residue, book, none());
    }

    public Standing withOverbook(Option<Overbook> stated) {
        return new Standing(h, residue, book, stated);
    }

    /// What may still be booked under `bound`: `H`, or what a guard or the controller's override leaves of it.
    public long free(long bound) {
        return Headroom.free(bound, book, overbook);
    }
}
