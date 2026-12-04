package org.pragmatica.temper.v2.agent.seam;

import java.util.List;

import org.pragmatica.temper.v2.agent.seam.HostTable.Figure;
import org.pragmatica.temper.v2.protocol.check.Components;


/// What one line of a host file came to: the line's key, whether the grammar names the key and with which kind of shape, and the
/// figures of a named key (one for a fixed shape, 0..n for a variadic one). A key the grammar does not name has no figures
/// here: its value was never read (C-S2-PARSE-2).
record Reading(String key, Kind kind, List<Figure> figures) {
    enum Kind {
        /// The grammar does not name the key: the line fits the generic form and its value is ignored.
        UNLISTED,
        /// A named key of a fixed shape: one figure.
        FIXED,
        /// A named key of a variadic shape: 0..n figures.
        VARIADIC
    }

    Reading(String key, Kind kind, List<Figure> figures) {
        this.key = key;
        this.kind = kind;
        this.figures = List.copyOf(figures);
        Components.nonNull(this);
    }

    static Reading reading(String key, Kind kind, List<Figure> figures) {
        return new Reading(key, kind, figures);
    }

    /// A line of a key the grammar does not name: its key is kept (a repeated key is refused), its value is not.
    static Reading reading(String key) {
        return reading(key, Kind.UNLISTED, List.of());
    }

    /// A line of a named key, with its figures.
    static Reading reading(String key, boolean variadic, List<Figure> figures) {
        return reading(key,
                       variadic
                       ? Kind.VARIADIC
                       : Kind.FIXED,
                       figures);
    }
}
