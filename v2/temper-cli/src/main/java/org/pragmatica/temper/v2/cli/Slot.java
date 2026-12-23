package org.pragmatica.temper.v2.cli;

import org.pragmatica.lang.Unit;


/// One value that a command running on one thread replaces as it goes.
final class Slot<T> {
    private T value;

    private Slot(T value) {
        this.value = value;
    }

    static <T> Slot<T> slot(T value) {
        return new Slot<>(value);
    }

    T get() {
        return value;
    }

    Unit set(T next) {
        value = next;

        return Unit.unit();
    }
}
