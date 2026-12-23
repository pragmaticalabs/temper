package org.pragmatica.temper.v2.controller;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

import org.pragmatica.temper.v2.protocol.spec.Spec;


/// What makes two runs "the same shape" (#576): the repository without case, the kind, the arguments and the test filter (`tests`
/// and `its`). The modules of `-pl` are a set: in another order they are the same shape, one module more is another one. The
/// `--bootstrap` modules are part of the shape too (MARKED GUESS: the ruling does not name them; the pre-step uses memory, and
/// a shape split too finely only starts without history). The commit, `--mem`, `--repeat` and the mutants are not part of it.
public record ShapeKey(String text) {
    private static final List<String> PROJECT_FLAGS = List.of("-pl", "--projects");

    public static ShapeKey shapeKey(Spec spec) {
        var others = new ArrayList<String>();
        var modules = new ArrayList<String>();

        split(spec.args(), others, modules);

        return new ShapeKey(atom(spec.repo().toLowerCase(Locale.ROOT)) + atom(spec.kind().text()) + list(others) + set(modules) + set(spec.tests()) + set(spec.its()) + spec.bootstrap()
                                                                                                                                                                            .map(ShapeKey::set)
                                                                                                                                                                            .or("-"));
    }

    private static void split(List<String> args, List<String> others, List<String> modules) {
        var index = 0;

        while (index < args.size()) {
            var token = args.get(index);
            var separate = PROJECT_FLAGS.contains(token) && index + 1 < args.size();
            var equals = token.indexOf('=');

            if (separate) {
                modules.addAll(modulesOf(args.get(index + 1)));
            } else if (equals > 0 && PROJECT_FLAGS.contains(token.substring(0, equals))) {
                modules.addAll(modulesOf(token.substring(equals + 1)));
            } else {
                others.add(token);
            }

            index += separate
                     ? 2
                     : 1;
        }
    }

    private static List<String> modulesOf(String value) {
        return Arrays.stream(value.split(","))
                     .map(String::trim)
                     .filter(module -> !module.isEmpty())
                     .toList();
    }

    private static String atom(String text) {
        return text.length() + ":" + text;
    }

    private static String list(List<String> entries) {
        return atom(String.valueOf(entries.size())) + entries.stream()
                                                             .map(ShapeKey::atom)
                                                             .collect(Collectors.joining());
    }

    private static String set(List<String> entries) {
        return list(entries.stream().distinct().sorted().toList());
    }
}
