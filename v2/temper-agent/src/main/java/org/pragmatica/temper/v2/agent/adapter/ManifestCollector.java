package org.pragmatica.temper.v2.agent.adapter;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.io.FileOps;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.manifest.ClassIndex;
import org.pragmatica.temper.v2.agent.manifest.ClassInfo;
import org.pragmatica.temper.v2.agent.manifest.ManifestError;
import org.pragmatica.temper.v2.agent.manifest.ManifestOutcome;
import org.pragmatica.temper.v2.agent.manifest.ManifestRules;
import org.pragmatica.temper.v2.agent.manifest.ManifestSpec;
import org.pragmatica.temper.v2.agent.manifest.PomModule;
import org.pragmatica.temper.v2.agent.manifest.read.ClassInfos;
import org.pragmatica.temper.v2.agent.manifest.read.EffectivePom;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostError.Absent;
import org.pragmatica.temper.v2.agent.seam.HostError.Unreadable;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.lang.Result.success;


/// The expected set of a run (WP3): the effective POM of the workspace, probed through the command seam ([PomProbe]), and the
/// test classes compiled in it, handed to [ManifestRules]. A probe that fails fails the call; a POM or class directory that
/// cannot be read, or one that leaves the workspace, is the outcome [ManifestOutcome.Unsupported] (Q-M1-7).
public record ManifestCollector(CommandRunner runner) {
    private static final String CLASS_SUFFIX = ".class";
    private static final Set<String> NOT_CLASSES = Set.of("module-info.class", "package-info.class");

    public static ManifestCollector manifestCollector(CommandRunner runner) {
        return new ManifestCollector(runner);
    }

    public Result<ManifestOutcome> expected(Path workspace, ManifestSpec spec) {
        return PomProbe.probe(runner, workspace, spec).map(xml -> outcome(workspace, spec, xml));
    }

    /// Not an absorption: a failure to scan IS the outcome the run reports, `ERROR(manifest: <reason>)` (G5).
    private static ManifestOutcome outcome(Path workspace, ManifestSpec spec, byte[] xml) {
        return scanned(workspace, spec, xml).fold(ManifestCollector::unsupported, outcome -> outcome);
    }

    /// The first failure found names the reason: a scan of thousands of class files collects every failure, and the
    /// composite's own text is no reason a reader can act on.
    private static ManifestOutcome unsupported(Cause cause) {
        return ManifestOutcome.Unsupported.unsupported(firstCause(cause));
    }

    private static Cause firstCause(Cause cause) {
        return cause instanceof Causes.CompositeCause composite
               ? Option.from(composite.stream().findFirst())
                       .map(ManifestCollector::firstCause)
                       .or(cause)
               : cause;
    }

    private static Result<ManifestOutcome> scanned(Path workspace, ManifestSpec spec, byte[] xml) {
        return EffectivePom.parse(xml,
                                  workspace.toString())
                           .flatMap(modules -> withClasses(workspace, modules).map(scan -> ManifestRules.manifest(scan.modules(),
                                                                                                                  spec,
                                                                                                                  scan.testClassesByModule(),
                                                                                                                  scan.index(),
                                                                                                                  scan.notReached())));
    }

    private static Result<Scan> withClasses(Path workspace, List<PomModule> modules) {
        return realPath(workspace).flatMap(real -> allModuleClasses(workspace, real, modules))
                       .map(classes -> Scan.scan(modules, classes));
    }

    private static Result<List<ModuleClasses>> allModuleClasses(Path workspace, Path real, List<PomModule> modules) {
        return Result.allOf(modules.stream().map(module -> moduleClasses(workspace, real, module)).toList());
    }

    private static Result<ModuleClasses> moduleClasses(Path workspace, Path real, PomModule module) {
        return Result.all(classesUnder(workspace,
                                       real,
                                       module.testOutputDirectory()),
                          classesUnder(workspace,
                                       real,
                                       module.outputDirectory()),
                          hasFiles(workspace,
                                   real,
                                   module.testSourceDirectory()))
                     .map((tests, main, sources) -> new ModuleClasses(module.path(),
                                                                      tests,
                                                                      main.or(List.of()),
                                                                      sources));
    }

    /// The classes compiled into `relative`; none when that directory does not exist (or is not a directory, a symlink
    /// included). A directory whose real path leaves the workspace is refused.
    private static Result<Option<List<ClassInfo>>> classesUnder(Path workspace, Path real, String relative) {
        var directory = workspace.resolve(relative).normalize();

        return directory(directory).flatMap(present -> present
                                                       ? confined(directory, real).flatMap(ManifestCollector::classesIn)
                                                                 .map(Option::some)
                                                       : success(none()));
    }

    /// Whether `path` is a directory (a symlink is not one); a path that is not there is none. Read as attributes, a read that
    /// can fail, never probed: a probe answers `false` for a path it cannot see, and that is not "absent".
    private static Result<Boolean> directory(Path path) {
        return HostAdapters.attributes(path,
                                       thrown -> attributeFailure(path, thrown),
                                       LinkOption.NOFOLLOW_LINKS)
                           .map(BasicFileAttributes::isDirectory)
                           .fold(cause -> cause instanceof Absent
                                          ? success(false)
                                          : cause.<Boolean> result(),
                                 Result::success);
    }

    private static HostError attributeFailure(Path path, Throwable thrown) {
        return thrown instanceof NoSuchFileException
               ? Absent.absent(path.toString())
               : Unreadable.unreadable(path.toString(),
                                       Causes.fromThrowable(thrown).message());
    }

    /// The classes under `real`, named by their path relative to it.
    private static Result<List<ClassInfo>> classesIn(Path real) {
        return classFiles(real).flatMap(found -> Result.allOf(found.stream().map(file -> classInfo(real, file)).toList()));
    }

    private static Result<Path> confined(Path directory, Path real) {
        return realPath(directory).filter(ManifestError.OutsideWorkspace.FACTORY.apply(directory.toString()),
                                          resolved -> resolved.startsWith(real));
    }

    private static Result<Path> realPath(Path path) {
        return Result.lift(thrown -> unreadable(path, thrown), () -> path.toRealPath());
    }

    /// Regular `.class` files under `directory`; symlinks are neither followed nor read.
    private static Result<List<Path>> classFiles(Path directory) {
        var visitor = new ClassFileVisitor();

        return Result.lift(thrown -> unreadable(directory, thrown),
                           () -> Files.walkFileTree(directory, visitor))
                     .map(_ -> visitor.found());
    }

    private static Result<ClassInfo> classInfo(Path directory, Path file) {
        return FileOps.readBytes(file).flatMap(bytes -> ClassInfos.read(directory.relativize(file).toString(),
                                                                        bytes));
    }

    /// Whether `relative` holds at least one regular file anywhere below it (symlinks not followed); false when it does
    /// not exist. A directory whose real path leaves the workspace is refused, as for the class directories.
    private static Result<Boolean> hasFiles(Path workspace, Path real, String relative) {
        var directory = workspace.resolve(relative).normalize();

        return directory(directory).flatMap(present -> present
                                                       ? confined(directory, real).flatMap(ManifestCollector::anyRegularFile)
                                                       : success(false));
    }

    private static Result<Boolean> anyRegularFile(Path directory) {
        var visitor = new FirstFileVisitor();

        return Result.lift(thrown -> unreadable(directory, thrown),
                           () -> Files.walkFileTree(directory, visitor))
                     .map(_ -> visitor.seen());
    }

    private static Cause unreadable(Path path, Throwable thrown) {
        return Unreadable.unreadable(path.toString(),
                                     thrown.getClass()
                                           .getSimpleName()
                                    + ": " + Option.option(thrown.getMessage()).or(""));
    }

    /// One module's compiled classes: `testClasses` none when its test output does not exist.
    private record ModuleClasses(String path,
                                 Option<List<ClassInfo>> testClasses,
                                 List<ClassInfo> mainClasses,
                                 boolean hasTestSources) {
        boolean notReached() {
            return hasTestSources && testClasses.isEmpty();
        }

        Stream<ClassInfo> all() {
            return Stream.concat(testClasses.or(List.of()).stream(),
                                 mainClasses.stream());
        }
    }

    /// The scan's inputs to [ManifestRules#manifest].
    private record Scan(List<PomModule> modules,
                        Map<String, List<ClassInfo>> testClassesByModule,
                        ClassIndex index,
                        Set<String> notReached) {
        static Scan scan(List<PomModule> modules, List<ModuleClasses> classes) {
            return new Scan(modules,
                            classes.stream()
                                   .filter(module -> module.testClasses()
                                                           .isPresent())
                                   .collect(Collectors.toMap(ModuleClasses::path,
                                                             module -> module.testClasses()
                                                                             .or(List.of()),
                                                             Scan::concatenated)),
                            ClassIndex.classIndex(classes.stream().flatMap(ModuleClasses::all).toList()),
                            classes.stream()
                                   .filter(ModuleClasses::notReached)
                                   .map(ModuleClasses::path)
                                   .collect(Collectors.toUnmodifiableSet()));
        }

        private static List<ClassInfo> concatenated(List<ClassInfo> first, List<ClassInfo> second) {
            return Stream.concat(first.stream(),
                                 second.stream())
                         .toList();
        }
    }

    /// Collects regular `.class` files; `walkFileTree` without `FOLLOW_LINKS` reports a symlink as a link, which is
    /// skipped, and never descends through a symlinked directory.
    private static final class ClassFileVisitor extends SimpleFileVisitor<Path> {
        private final List<Path> found = new ArrayList<>();

        @Override
        public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
            if (attributes.isRegularFile() && isClassFile(file)) {
                found.add(file);
            }

            return FileVisitResult.CONTINUE;
        }

        private static boolean isClassFile(Path file) {
            var name = file.getFileName().toString();

            return name.endsWith(CLASS_SUFFIX) && !NOT_CLASSES.contains(name);
        }

        List<Path> found() {
            return List.copyOf(found);
        }
    }

    /// Stops at the first regular file; a symlink is reported as a link and is not one.
    private static final class FirstFileVisitor extends SimpleFileVisitor<Path> {
        private boolean seen;

        @Override
        public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
            seen = seen || attributes.isRegularFile();

            return seen
                   ? FileVisitResult.TERMINATE
                   : FileVisitResult.CONTINUE;
        }

        boolean seen() {
            return seen;
        }
    }
}
