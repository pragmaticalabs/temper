package org.pragmatica.temper.v2.cli;

import java.util.List;
import java.util.Map;

import org.pragmatica.lang.Option;


/// What the `-pl` check reads of one `pom.xml` (#372): its own and its parent's coordinates as written (properties not yet
/// resolved), its `<properties>`, the versions its `<dependencyManagement>` gives by `groupId:artifactId`, its direct `<dependencies>`
/// and its `<modules>`.
public record Pom(Option<String> groupId,
                  Option<String> artifactId,
                  Option<String> version,
                  Option<String> parentGroupId,
                  Option<String> parentVersion,
                  Map<String, String> properties,
                  Map<String, String> managed,
                  List<Dependency> dependencies,
                  List<String> modules) {
    public static Pom pom(Option<String> groupId,
                          Option<String> artifactId,
                          Option<String> version,
                          Option<String> parentGroupId,
                          Option<String> parentVersion,
                          Map<String, String> properties,
                          Map<String, String> managed,
                          List<Dependency> dependencies,
                          List<String> modules) {
        return new Pom(groupId,
                       artifactId,
                       version,
                       parentGroupId,
                       parentVersion,
                       properties,
                       managed,
                       dependencies,
                       modules);
    }

    /// A direct dependency as written: the version is none when the pom gives none.
    public record Dependency(String groupId, String artifactId, Option<String> version) {
        public static Dependency dependency(String groupId, String artifactId, Option<String> version) {
            return new Dependency(groupId, artifactId, version);
        }
    }
}
