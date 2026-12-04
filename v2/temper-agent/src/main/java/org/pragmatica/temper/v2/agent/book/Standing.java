package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.temper.v2.agent.memory.Headroom;


/// The agent's bound at one decision (D761-762): `H = Q - A - pinned_residue`, the book's sum, and `free = H - book`. The poll
/// reports `free = H - book` and `pinned_residue`; the offer check compares against the same values.
public record Standing(long h, long residue, long book) {
    public static Standing standing(long h, long residue, long book) {
        return new Standing(h, residue, book);
    }

    public long free() {
        return Headroom.free(h, book);
    }
}
