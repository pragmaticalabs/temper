package org.pragmatica.temper.v2.cli.prove;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.Refusal;


/// What a selection of reactor modules still lacks: the one question the submit check asks of the reactor.
public sealed interface Upstream {
    static Result<Option<String>> missing(Map<String, String> poms,
                                          XmlReader reader,
                                          List<String> selected,
                                          List<String> installed) {
        return Reactor.load(poms, reader).flatMap(reactor -> lacking(reactor, selected, installed));
    }

    /// An entry that is no module directory (an exclusion, an artifact id, a typo) leaves the selection unknown.
    private static Result<Option<String>> lacking(Reactor reactor, List<String> selected, List<String> installed) {
        var directories = selected.stream().map(Upstream::directory).toList();

        return selected.contains("") || !reactor.modules()
                                                .keySet()
                                                .containsAll(directories)
               ? Refusal.usage("an entry of -pl is not a module directory").result()
               : Result.success(first(reactor, directories, reactor.closure(installed)));
    }

    /// `.` is how `-pl` spells the module at the root.
    private static String directory(String entry) {
        return entry.equals(".")
               ? ""
               : entry;
    }

    /// The root holds the reactor itself and is not an upstream to build.
    private static Option<String> first(Reactor reactor, List<String> selected, Set<String> installed) {
        return Option.from(selected.stream()
                                   .flatMap(entry -> reactor.closure(List.of(entry))
                                                            .stream())
                                   .filter(module -> !module.isEmpty()
                                                     && !selected.contains(module)
                                                     && !installed.contains(module))
                                   .findFirst());
    }

    record unused() implements Upstream {}
}
