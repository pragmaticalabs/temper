package org.pragmatica.temper.v2.agent.drift;

import java.util.List;
import java.util.stream.Stream;


/// The differences the drift reads report are lists of text, empty when the host agrees with its terms.
sealed interface Differences {
    /// Empty when `agrees`, else the one message.
    static List<String> unless(boolean agrees, String message) {
        return agrees
               ? List.of()
               : List.of(message);
    }

    static List<String> flatten(List<List<String>> lists) {
        return lists.stream()
                    .flatMap(List::stream)
                    .toList();
    }

    static List<String> concat(List<String> first, List<String> second) {
        return Stream.concat(first.stream(),
                             second.stream())
                     .toList();
    }

    record unused() implements Differences {}
}
