package org.pragmatica.temper.v2.cli;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;


/// The arguments of one verb split into positionals, `--name value` pairs and bare switches; a flag the verb does not name, or a
/// valued flag with no value, is a usage refusal (30).
public record Flags(List<String> positional, Map<String, String> values, Set<String> switches) {
    public static Result<Flags> parse(List<String> args, Set<String> valued, Set<String> bare) {
        var positional = new ArrayList<String>();
        var values = new HashMap<String, String>();
        var switches = new HashSet<String>();

        for (var index = 0; index < args.size(); index++) {
            var arg = args.get(index);

            if (valued.contains(arg)) {
                if (index + 1 >= args.size()) {
                    return Refusal.usage(arg + " needs a value").result();
                }

                if (values.containsKey(arg)) {
                    return Refusal.usage(arg + " given more than once").result();
                }

                values.put(arg, args.get(++index));
            } else if (bare.contains(arg)) {
                switches.add(arg);
            } else if (arg.startsWith("--")) {
                return Refusal.usage("unknown flag " + arg).result();
            } else {
                positional.add(arg);
            }
        }

        return Result.success(new Flags(List.copyOf(positional), Map.copyOf(values), Set.copyOf(switches)));
    }

    public Option<String> value(String name) {
        return Option.option(values.get(name));
    }

    public boolean has(String name) {
        return switches.contains(name);
    }
}
