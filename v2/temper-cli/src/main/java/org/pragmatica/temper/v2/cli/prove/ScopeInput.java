package org.pragmatica.temper.v2.cli.prove;

import java.util.List;
import java.util.Map;


/// What the scope is computed from: the XML files of the branch point and of the head commit (path in the repository -> text), and the
/// changed paths. Files are keyed by path, not directory, because a `<module>` entry may name a pom file that is not `pom.xml`.
public record ScopeInput(Map<String, String> branchPoint, Map<String, String> head, List<String> changed) {
    public static ScopeInput scopeInput(Map<String, String> branchPoint,
                                        Map<String, String> head,
                                        List<String> changed) {
        return new ScopeInput(Map.copyOf(branchPoint), Map.copyOf(head), List.copyOf(changed));
    }
}
