package org.pragmatica.temper.v2.cli.prove;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.Refusal;


/// Which paths name a module of the reactor under one root pom: the root and everything its `<modules>` lists reach, those of
/// profiles included. A pom of the walk that cannot be read is a failure: the reactor is then not known.
public sealed interface ModulePaths {
    /// The first of `paths` (taken from the directory of `root`, the pom or its directory as `-f` names it) that is neither the
    /// directory nor the pom of a reached module, as a path from the repository root; none when there is none. A path that leaves
    /// the repository is not judged.
    static Result<Option<Outside>> outside(Map<String, String> poms,
                                           XmlReader reader,
                                           String root,
                                           List<String> paths) {
        var file = poms.containsKey(root)
                   ? Option.some(root)
                   : RepoPaths.resolve(root, "pom.xml").filter(poms::containsKey);

        return file.toResult(Refusal.usage("no root pom at " + root))
                   .flatMap(pom -> reached(poms, reader, pom))
                   .map(reached -> first(reached,
                                         RepoPaths.directory(file.or("")),
                                         paths));
    }

    /// The path as it was written and where it leads from the repository root.
    record Outside(String written, String path) {
        public static Outside outside(String written, String path) {
            return new Outside(written, path);
        }
    }

    private static Option<Outside> first(Set<String> reached, String base, List<String> paths) {
        return Option.from(paths.stream()
                                .flatMap(written -> RepoPaths.resolve(base, written)
                                                             .map(path -> Outside.outside(written, path))
                                                             .stream())
                                .filter(entry -> !reached.contains(entry.path()))
                                .findFirst());
    }

    /// The directory and the pom file of every module reached from `root`.
    private static Result<Set<String>> reached(Map<String, String> poms, XmlReader reader, String root) {
        var names = new HashSet<String>();
        var pending = new ArrayDeque<String>();

        pending.add(root);
        while (!pending.isEmpty()) {
            var file = pending.poll();

            if (!names.add(file)) {
                continue;
            }

            names.add(RepoPaths.directory(file));
            var children = children(poms, reader, file);

            if (children.isFailure()) {
                return children.map(_ -> names);
            }

            pending.addAll(children.or(List.of()));
        }

        return Result.success(names);
    }

    private static Result<List<String>> children(Map<String, String> poms, XmlReader reader, String file) {
        return reader.read(file,
                           poms.get(file))
                     .map(project -> Pom.pom(file, project))
                     .flatMap(pom -> Result.allOf(pom.moduleEntries()
                                                     .map(entry -> child(poms,
                                                                         pom.directory(),
                                                                         entry))
                                                     .toList()));
    }

    /// A `<module>` names a directory holding a `pom.xml`, or a pom file.
    private static Result<String> child(Map<String, String> poms, String directory, String entry) {
        return RepoPaths.resolve(directory, entry)
                        .flatMap(path -> poms.containsKey(path)
                                         ? Option.some(path)
                                         : Option.some(RepoPaths.join(path, "pom.xml")).filter(poms::containsKey))
                        .toResult(Refusal.usage("no pom for module " + entry + " of " + directory));
    }

    record unused() implements ModulePaths {}
}
