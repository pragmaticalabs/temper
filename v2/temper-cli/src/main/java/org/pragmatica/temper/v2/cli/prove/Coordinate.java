package org.pragmatica.temper.v2.cli.prove;

import java.util.ArrayList;
import java.util.List;


/// A groupId and artifactId as a pom writes them. Either side may still hold a property, a declaration's or an artifact's own.
record Coordinate(String group, String artifact) {
    static Coordinate coordinate(String group, String artifact) {
        return new Coordinate(group, artifact);
    }

    /// The built-in properties replaced by the consuming module's values: Maven evaluates an inherited declaration in the child.
    Coordinate in(Coordinate own, String parentGroup) {
        return coordinate(resolved(group, own, parentGroup), resolved(artifact, own, parentGroup));
    }

    private static String resolved(String raw, Coordinate own, String parentGroup) {
        return raw.replace("${project.groupId}", own.group)
                  .replace("${pom.groupId}", own.group)
                  .replace("${groupId}", own.group)
                  .replace("${project.parent.groupId}", parentGroup)
                  .replace("${project.artifactId}", own.artifact);
    }

    boolean doubtful() {
        return literals(group).size() > 1 || literals(artifact).size() > 1;
    }

    /// Whether this declaration may name `target`. Doubt selects more, from either side: with a property left in any part the group is not
    /// compared, and a property inside an artifactId stands for any text.
    boolean mayName(Coordinate target) {
        return (doubtful() || target.doubtful() || group.equals(target.group)) && overlap(literals(artifact),
                                                                                          literals(target.artifact));
    }

    /// The text around the properties: one element when there is none.
    private static List<String> literals(String text) {
        var parts = new ArrayList<String>();
        var from = 0;
        var open = text.indexOf("${");
        var close = text.indexOf('}', open + 2);

        while (open >= 0 && close >= 0) {
            parts.add(text.substring(from, open));
            from = close + 1;
            open = text.indexOf("${", from);
            close = text.indexOf('}', open + 2);
        }

        parts.add(text.substring(from));

        return parts;
    }

    /// Whether some name fits both; with a property on both sides one always may.
    private static boolean overlap(List<String> left, List<String> right) {
        return left.size() > 1 && right.size() > 1 || (left.size() == 1
                                                       ? fits(right, left.getFirst())
                                                       : fits(left, right.getFirst()));
    }

    /// The literal parts found in `name` in order, the first at its start and the last at its end.
    private static boolean fits(List<String> parts, String name) {
        if (parts.size() == 1) {
            return parts.getFirst()
                        .equals(name);
        }

        var end = name.length() - parts.getLast().length();
        var position = parts.getFirst().length();

        if (position > end || !name.startsWith(parts.getFirst()) || !name.endsWith(parts.getLast())) {
            return false;
        }

        for (var part : parts.subList(1, parts.size() - 1)) {
            var found = name.indexOf(part, position);

            if (found < 0 || found + part.length() > end) {
                return false;
            }

            position = found + part.length();
        }

        return true;
    }
}
