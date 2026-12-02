package org.pragmatica.temper.v2.protocol.spec;

import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;


/// A selection per plugin (VR2, VR4): `-Dtest` for surefire's unit tests, `-Dit.test` for failsafe's integration tests, each
/// with the failIfNoSpecifiedTests flag of its own plugin. A plugin with no entries gets neither flag.
public record Selection(Option<String> surefire, Option<String> failsafe) {
    public static Selection selection(List<String> tests, List<String> its) {
        return new Selection(joined(tests), joined(its));
    }

    /// The only writer of `-Dtest`, `-Dit.test` and the failIfNoSpecifiedTests flags.
    public List<String> arguments() {
        return Stream.concat(surefire.map(list -> List.of("-Dtest=" + list, "-Dsurefire.failIfNoSpecifiedTests=false"))
                                     .or(List.of())
                                     .stream(),
                             failsafe.map(list -> List.of("-Dit.test=" + list, "-Dfailsafe.failIfNoSpecifiedTests=false"))
                                     .or(List.of())
                                     .stream())
                     .toList();
    }

    private static Option<String> joined(List<String> entries) {
        return Option.option(entries)
                     .filter(list -> !list.isEmpty())
                     .map(list -> String.join(",", list));
    }
}
