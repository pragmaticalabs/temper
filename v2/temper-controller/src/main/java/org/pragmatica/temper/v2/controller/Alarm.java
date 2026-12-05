package org.pragmatica.temper.v2.controller;

import org.pragmatica.lang.Option;


/// One open alarm of §9: its name and, when it is about one host or ticket, that subject. `text()` is the alarm's id
/// (`host-stale(cloudbb-9)`), the one the router's push compares to find a new alarm.
public record Alarm(String name, Option<String> subject) {
    public static Alarm alarm(String name, Option<String> subject) {
        return new Alarm(name, subject);
    }

    public static Alarm about(String name, String subject) {
        return new Alarm(name, Option.some(subject));
    }

    public static Alarm fleetWide(String name) {
        return new Alarm(name, Option.none());
    }

    public String text() {
        return subject.map(about -> name + "(" + about + ")")
                      .or(name);
    }
}
