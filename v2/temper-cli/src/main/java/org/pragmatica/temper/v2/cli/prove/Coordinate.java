package org.pragmatica.temper.v2.cli.prove;

import java.util.Arrays;
import java.util.regex.Pattern;
import java.util.stream.Collectors;


/// A groupId and artifactId as a pom writes them. A declared coordinate may still hold a property; an artifact's own coordinate is plain.
record Coordinate(String group, String artifact) {
    private static final Pattern PROPERTY = Pattern.compile("\\$\\{[^}]*}");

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

    /// Whether this declaration may name `target`. Doubt selects more: with a property left in either part the group is not compared,
    /// and a property inside the artifactId stands for any text.
    boolean mayName(Coordinate target) {
        var doubtful = PROPERTY.matcher(group).find() || PROPERTY.matcher(artifact).find();

        return (doubtful || group.equals(target.group)) && Pattern.matches(anyFor(artifact), target.artifact);
    }

    private static String anyFor(String artifact) {
        return Arrays.stream(PROPERTY.split(artifact, -1))
                     .map(Pattern::quote)
                     .collect(Collectors.joining(".*"));
    }
}
