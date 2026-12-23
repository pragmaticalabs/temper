package org.pragmatica.temper.v2.cli.prove;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.Refusal;


/// The Maven arguments that skip a module's own tags (`skippedTags` of its rule): one per plugin the goal runs, each the build
/// file's value followed by the module's tags, because `-D` replaces that value. A plugin that takes its exclusions from
/// elsewhere would ignore the argument: the module is refused by name.
sealed interface Arguments {
    static Result<List<String>> skipping(Reactor reactor, ProveFile file, String module) {
        var rule = file.rule(module);
        var own = rule.map(found -> List.copyOf(found.skippedTags().keySet())).or(List.of());

        if (own.isEmpty()) {
            return Result.success(List.of());
        }

        var goal = rule.flatMap(ProveFile.ModuleRule::goal).or("verify");
        var exclusions = Exclusions.exclusions(reactor, file, module);
        var running = exclusions.plugins()
                                .filter(plugin -> plugin.skippedBy()
                                                        .isEmpty() && exclusions.usable(plugin))
                                .toList();
        var deaf = Option.from(running.stream().filter(plugin -> !plugin.takesArgument()).findFirst());

        return deaf.map(plugin -> refused(module,
                                          deafness(plugin)))
                   .or(() -> running.isEmpty()
                             ? refused(module, "no test plugin runs under goal " + goal)
                             : Result.success(running.stream().map(plugin -> argument(plugin, own)).toList()));
    }

    private static String deafness(Exclusions.Plugin plugin) {
        return plugin.diverging()
               ? plugin.name() + " has different excludedGroups in its executions"
               : plugin.name()
                + " takes its exclusions from " + plugin.written()
                                                        .or("no excludedGroups element")
                + ", not from ${" + plugin.property()
                + "}";
    }

    private static Result<List<String>> refused(String module, String why) {
        return Refusal.usage("prove.json: modules." + module + ".skippedTags: the argument would do nothing: " + why).result();
    }

    private static String argument(Exclusions.Plugin plugin, List<String> own) {
        return "-D" + plugin.property()
             + "=" + Stream.concat(plugin.tags().stream(),
                                   own.stream())
                           .distinct()
                           .collect(Collectors.joining(","));
    }

    record unused() implements Arguments {}
}
