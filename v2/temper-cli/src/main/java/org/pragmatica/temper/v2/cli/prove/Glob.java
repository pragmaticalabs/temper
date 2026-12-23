package org.pragmatica.temper.v2.cli.prove;

import java.util.regex.Pattern;


/// A pattern of `prove.json`, read as a `.gitignore` pattern is: without a `/` it matches the file name at any depth, with one the
/// whole path. `*` and `?` stay inside one segment, `**` crosses segments, and `**` followed by `/` may be no segment at all.
sealed interface Glob {
    Pattern TOKEN = Pattern.compile("\\*\\*/|\\*\\*|\\*|\\?|[^*?]+");

    static boolean matches(String glob, String path) {
        var subject = glob.contains("/")
                      ? path
                      : path.substring(path.lastIndexOf('/') + 1);

        return Pattern.matches(TOKEN.matcher(glob)
                                    .results()
                                    .map(found -> regex(found.group()))
                                    .reduce("", String::concat),
                               subject);
    }

    private static String regex(String token) {
        return switch (token) {
            case "**/" -> "(?:.*/)?";
            case "**" -> ".*";
            case "*" -> "[^/]*";
            case "?" -> "[^/]";
            default -> Pattern.quote(token);
        };
    }

    record unused() implements Glob {}
}
