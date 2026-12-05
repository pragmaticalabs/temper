package org.pragmatica.temper.v2.cli.adapter;

import java.util.List;

import org.pragmatica.lang.Option;


/// A verb's answer with the open alarms beside it (G7: every answer carries them). The alarms are absent when their own read
/// failed: the verb still answers, and prints `alarms ?`.
public record Answered<T>(T body, Option<List<String>> alarms) {
    public static <T> Answered<T> answered(T body, Option<List<String>> alarms) {
        return new Answered<>(body, alarms);
    }
}
