package org.pragmatica.temper.v2.cli;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;


/// The `-pl` without `-am` refusal (#372). Every job builds against its own Maven repository, so a module selected with `-pl` whose
/// direct dependency is another module of the same reactor, at the reactor's version, can resolve it only when `-am` builds it in that
/// job; the run would sit in the queue and die in seconds. This reads the root pom of `--src` and `<modules>` recursively and refuses
/// at submit, naming the module, the reactor dependency and the fix. `--allow-pl` is the override for an artifact the host's seed holds
/// (the CLI cannot see the seed). `--tests` exempts nothing.
/// MARKED GUESSES: the poms are read from the working directory, which `Sources.bundle` has proven equal to the committed `HEAD`, and
/// the check runs after that proof; a pom that cannot be read or resolved makes the check say so and the submit proceeds, because a
/// refusal on a guess is worse than a late failure; a dependency on a module that is itself selected by the same `-pl` is not a
/// refusal, because the job's reactor holds both; a dependency with no version anywhere whose GA is a reactor module counts as
/// in-reactor; `dependencyManagement` is read from the root pom only; a selector that matches no module is left to Maven.
public sealed interface ReactorCheck {
    String ALLOW = "--allow-pl";
    Set<String> ALSO_MAKE = Set.of("-am", "--also-make");
    Set<String> PROJECTS = Set.of("-pl", "--projects");
    int ROUNDS = 8;

    /// A module of the reactor: its directory relative to the root (`""` for the root), its coordinates, and its direct dependencies.
    record Module(String dir, String groupId, String artifactId, String version, List<Dep> deps) {
        public static Module module(String dir, String groupId, String artifactId, String version, List<Dep> deps) {
            return new Module(dir, groupId, artifactId, version, deps);
        }

        String ga() {
            return groupId + ":" + artifactId;
        }
    }

    /// A direct dependency, its version resolved against the module that declares it (none when no pom gives one).
    record Dep(String groupId, String artifactId, Option<String> version) {
        public static Dep dep(String groupId, String artifactId, Option<String> version) {
            return new Dep(groupId, artifactId, version);
        }

        String ga() {
            return groupId + ":" + artifactId;
        }
    }

    /// The check could not be made; the submit proceeds with this said.
    record Unreadable(String message) implements Cause {
        public static Unreadable unreadable(String message) {
            return new Unreadable(message);
        }
    }

    /// None when the submit may go on; some note when the check could not be made (the submit goes on, the note is printed); a refusal when
    /// the command selects a module that depends on its own reactor with no `-am`.
    static Result<Option<String>> check(String kind, List<String> command, boolean allowPl, String src, Sources sources) {
        var selectors = selectors(command);

        return allowPl || selectors.isEmpty() || command.stream().anyMatch(ALSO_MAKE::contains)
               ? Result.success(Option.<String> none())
               : load(src, sources).<Result<Option<String>>> fold(cause -> Result.success(Option.some(note(cause))),
                                         reactor -> refused(kind, reactor, selectors));
    }

    private static String note(Cause cause) {
        return "temper: the -pl check could not be made (" + cause.message() + "); submitting as asked";
    }

    private static Result<Option<String>> refused(String kind, List<Module> reactor, List<String> selectors) {
        var chosen = reactor.stream().filter(module -> selectors.stream().anyMatch(selector -> matches(module, selector))).toList();

        return chosen.stream()
                     .flatMap(module -> module.deps().stream().filter(dep -> inReactor(dep, module, reactor, chosen)).map(dep -> message(kind, module, dep)))
                     .findFirst()
                     .<Result<Option<String>>> map(text -> Refusal.usage(text).result())
                     .orElseGet(() -> Result.success(Option.<String> none()));
    }

    private static String message(String kind, Module module, Dep dep) {
        return kind + ": -pl selects " + module.ga() + " (" + (module.dir().isEmpty() ? "." : module.dir())
               + "), which depends on " + dep.ga() + ", a module of the same reactor at its version "
               + dep.version().or(module.version())
               + "; every job builds against its own Maven repository, so that module is not there unless the job builds it: add -am"
               + " (or --allow-pl if that artifact is in the host's seed)";
    }

    private static boolean inReactor(Dep dep, Module module, List<Module> reactor, List<Module> chosen) {
        return reactor.stream()
                      .filter(other -> other.ga().equals(dep.ga()) && !chosen.contains(other))
                      .anyMatch(other -> dep.version().map(version -> version.equals(other.version())).or(true));
    }

    private static boolean matches(Module module, String selector) {
        return selector.startsWith(":")
               ? module.artifactId().equals(selector.substring(1))
               : selector.contains(":")
                 ? module.ga().equals(selector)
                 : module.dir().equals(normalized(selector));
    }

    private static String normalized(String path) {
        var parts = new ArrayList<String>();

        Arrays.stream(path.replace('\\', '/').split("/")).filter(part -> !part.isEmpty() && !part.equals(".")).forEach(part -> fold(parts, part));

        return String.join("/", parts);
    }

    private static void fold(List<String> parts, String part) {
        if (part.equals("..") && !parts.isEmpty()) {
            parts.removeLast();
        } else {
            parts.add(part);
        }
    }

    /// The modules `-pl`/`--projects` (also `-pl=` and `--projects=`) names; an exclusion (`!x`) selects nothing, an optional marker (`?x`) is dropped.
    static List<String> selectors(List<String> command) {
        var found = new ArrayList<String>();

        for (var index = 0; index < command.size(); index++) {
            var token = command.get(index);

            if (PROJECTS.contains(token) && index + 1 < command.size()) {
                found.addAll(split(command.get(++index)));
            } else if (token.startsWith("-pl=") || token.startsWith("--projects=")) {
                found.addAll(split(token.substring(token.indexOf('=') + 1)));
            }
        }

        return List.copyOf(found);
    }

    private static List<String> split(String value) {
        return Arrays.stream(value.split(","))
                     .map(String::strip)
                     .map(item -> item.startsWith("?") ? item.substring(1) : item)
                     .filter(item -> !item.isEmpty() && !item.startsWith("!"))
                     .toList();
    }

    /// The reactor of `src`: the root pom, then `<modules>` recursively, each read through `sources`.
    private static Result<List<Module>> load(String src, Sources sources) {
        var into = new ArrayList<Module>();

        return pom(src, sources, "").flatMap(root -> collect(src, sources, root, root, "", into));
    }

    private static Result<List<Module>> collect(String src, Sources sources, Element root, Element project, String dir, List<Module> into) {
        var module = module(root, project, dir);

        if (module.isFailure()) {
            return module.map(_ -> into);
        }

        module.onSuccess(into::add);
        return children(src, sources, root, project, dir, into);
    }

    private static Result<List<Module>> children(String src, Sources sources, Element root, Element project, String dir, List<Module> into) {
        for (var name : modules(project)) {
            var childDir = normalized(dir.isEmpty() ? name : dir + "/" + name);
            var done = pom(src, sources, childDir).flatMap(element -> collect(src, sources, root, element, childDir, into));

            if (done.isFailure()) {
                return done;
            }
        }

        return Result.success(into);
    }

    private static List<String> modules(Element project) {
        return child(project, "modules").map(modules -> elements(modules, "module").stream().map(ReactorCheck::text).toList()).or(List.of());
    }

    private static Result<Element> pom(String src, Sources sources, String dir) {
        var path = dir.isEmpty() ? "pom.xml" : dir + "/pom.xml";

        return sources.file(src, path)
                      .flatMap(text -> parsed(path, text));
    }

    private static Result<Element> parsed(String path, String text) {
        return Result.lift(thrown -> Unreadable.unreadable(path + " is not a readable pom: " + thrown.getMessage()),
                           (ThrowingFn0<Element>) () -> parse(text));
    }

    private static Element parse(String text) throws Exception {
        var factory = DocumentBuilderFactory.newInstance();

        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return factory.newDocumentBuilder().parse(new InputSource(new StringReader(text))).getDocumentElement();
    }

    private static Result<Module> module(Element root, Element project, String dir) {
        var properties = properties(root, project);
        var parent = child(project, "parent");
        var parentVersion = parent.flatMap(element -> own(element, "version"));
        var rawVersion = own(project, "version").orElse(parentVersion).or("");

        properties.put("project.version", rawVersion);
        parentVersion.onPresent(version -> properties.put("project.parent.version", version));
        var group = own(project, "groupId").orElse(parent.flatMap(element -> own(element, "groupId"))).or("");

        properties.put("project.groupId", group);
        return Result.all(resolved(properties, rawVersion, dir + " version"),
                          dependencies(root, project, properties, dir))
                     .map((version, deps) -> Module.module(dir, group, own(project, "artifactId").or(""), version, deps));
    }

    private static Map<String, String> properties(Element root, Element project) {
        var properties = new HashMap<String, String>();

        child(root, "properties").onPresent(element -> read(element, properties));
        child(project, "properties").onPresent(element -> read(element, properties));
        return properties;
    }

    private static void read(Element element, Map<String, String> into) {
        for (var node = element.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element property) {
                into.put(property.getTagName(), text(property));
            }
        }
    }

    private static Result<List<Dep>> dependencies(Element root, Element project, Map<String, String> properties, String dir) {
        var managed = managed(root);
        List<Dep> deps = new ArrayList<>();

        for (var dependency : child(project, "dependencies").map(element -> elements(element, "dependency")).or(List.of())) {
            var group = own(dependency, "groupId").or("");
            var artifact = own(dependency, "artifactId").or("");
            var raw = own(dependency, "version").orElse(Option.option(managed.get(group + ":" + artifact)));
            var version = raw.map(value -> resolved(properties, value, dir + " dependency " + group + ":" + artifact));

            if (version.map(Result::isFailure).or(false)) {
                return version.map(result -> result.map(_ -> deps)).or(Result.success(deps));
            }

            deps.add(Dep.dep(resolved(properties, group, dir).or(group), artifact, version.map(result -> result.or(""))));
        }

        return Result.success(deps);
    }

    private static Map<String, String> managed(Element root) {
        var managed = new HashMap<String, String>();

        child(root, "dependencyManagement").flatMap(element -> child(element, "dependencies"))
                                           .onPresent(element -> elements(element, "dependency").forEach(dependency -> own(dependency, "version").onPresent(version -> managed.put(own(dependency, "groupId").or("") + ":" + own(dependency, "artifactId").or(""),
                                                                                                                                                                                   version))));
        return managed;
    }

    private static Result<String> resolved(Map<String, String> properties, String value, String what) {
        var current = value;

        for (var round = 0; round < ROUNDS && current.contains("${"); round++) {
            current = substituted(properties, current);
        }

        return current.contains("${")
               ? Unreadable.unreadable(what + " is not resolvable: " + current).<String> result()
               : Result.success(current);
    }

    private static String substituted(Map<String, String> properties, String value) {
        var result = value;

        for (var entry : properties.entrySet()) {
            result = result.replace("${" + entry.getKey() + "}", entry.getValue());
        }

        return result;
    }

    private static Option<Element> child(Element parent, String name) {
        var found = elements(parent, name);

        return found.isEmpty()
               ? Option.none()
               : Option.some(found.getFirst());
    }

    private static List<Element> elements(Element parent, String name) {
        var found = new ArrayList<Element>();

        for (var node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node.getNodeType() == Node.ELEMENT_NODE && node instanceof Element element && element.getTagName().equals(name)) {
                found.add(element);
            }
        }

        return found;
    }

    private static Option<String> own(Element parent, String name) {
        return child(parent, name).map(ReactorCheck::text);
    }

    private static String text(Element element) {
        return element.getTextContent().strip();
    }

    record unused() implements ReactorCheck {}
}
