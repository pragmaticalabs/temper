package org.pragmatica.temper.v2.cli;

/// The default `temper queue` listing: the JSON array to print and how many sealed rows it left out (told on stderr, so stdout stays the array).
public record Bounded(String body, int cut) {
    public static Bounded bounded(String body, int cut) {
        return new Bounded(body, cut);
    }
}
