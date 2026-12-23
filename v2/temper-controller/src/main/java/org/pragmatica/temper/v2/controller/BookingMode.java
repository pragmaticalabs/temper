package org.pragmatica.temper.v2.controller;

import java.util.stream.Stream;

import org.pragmatica.lang.Option;


/// What a submit books (#576): with `off` what was asked, and nothing learned is stored; with `shadow` what was asked, the learned
/// value being stored beside it; with `on` the learned value.
public enum BookingMode {
    OFF("off"),
    SHADOW("shadow"),
    ON("on");
    /// The mode while none was ever set.
    public static final BookingMode UNSET = SHADOW;
    /// The switch-off judges no fewer runs than this.
    static final long JUDGED_RUNS = 50;
    static final long KILLS_PERCENT = 2;
    private final String text;
    BookingMode(String text) {
        this.text = text;
    }
    public String text() {
        return text;
    }
    /// The mode of that name, none for any other text.
    public static Option<BookingMode> bookingMode(String text) {
        return Option.from(Stream.of(values()).filter(mode -> mode.text.equals(text)).findFirst());
    }
    /// True when `killed` of the `ended` runs booked below asked are too many to go on with `on`: at least [#JUDGED_RUNS] ended
    /// and more than [#KILLS_PERCENT] % of them hit their own limit.
    public static boolean killsTooMany(long ended, long killed) {
        return ended >= JUDGED_RUNS && killed * 100 > ended * KILLS_PERCENT;
    }
}
