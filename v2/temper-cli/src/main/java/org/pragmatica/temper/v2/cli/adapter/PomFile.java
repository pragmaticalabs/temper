package org.pragmatica.temper.v2.cli.adapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.Pom;
import org.pragmatica.temper.v2.cli.Refusal;

import org.w3c.dom.Element;


/// One `pom.xml` of a checkout, read for the `-pl` check (#372): the file is parsed with doctype declarations refused, and only the
/// elements the check uses are kept (`Pom`). A file that cannot be read, or is not a pom, is a refusal naming the file; the check
/// reports it as a check that could not be made.
public sealed interface PomFile {
    static Result<Pom> read(Path file) {
        return document(file).map(PomFile::pom);
    }

    private static Result<Element> document(Path file) {
        return secure(file).flatMap(builder -> Result.lift(unreadable(file),
                                                           (ThrowingFn0<Element>)() -> builder.parse(file.toFile())
                                                                                              .getDocumentElement()));
    }

    private static Result<DocumentBuilder> secure(Path file) {
        return Result.lift(unreadable(file),
                           (ThrowingFn0<DocumentBuilderFactory>) DocumentBuilderFactory::newInstance)
                     .flatMap(factory -> feature(factory, file, XMLConstants.FEATURE_SECURE_PROCESSING))
                     .flatMap(factory -> feature(factory, file, "http://apache.org/xml/features/disallow-doctype-decl"))
                     .flatMap(factory -> Result.lift(unreadable(file),
                                                     (ThrowingFn0<DocumentBuilder>) factory::newDocumentBuilder));
    }

    private static Result<DocumentBuilderFactory> feature(DocumentBuilderFactory factory, Path file, String name) {
        return Result.lift(unreadable(file),
                           () -> factory.setFeature(name, true))
                     .map(_ -> factory);
    }

    private static Fn1<Cause, Throwable> unreadable(Path file) {
        return thrown -> Refusal.usage(file + " is not a readable pom: " + thrown.getMessage());
    }

    private static Pom pom(Element project) {
        var parent = child(project, "parent");

        return Pom.pom(own(project, "groupId"),
                       own(project, "artifactId"),
                       own(project, "version"),
                       parent.flatMap(element -> own(element, "groupId")),
                       parent.flatMap(element -> own(element, "version")),
                       properties(project),
                       managed(project),
                       dependencies(project),
                       child(project, "modules").map(element -> elements(element, "module").stream()
                                                                        .map(PomFile::text)
                                                                        .toList())
                            .or(List.of()));
    }

    private static Map<String, String> properties(Element project) {
        return child(project, "properties").map(PomFile::propertiesOf)
                    .or(Map.of());
    }

    private static Map<String, String> propertiesOf(Element element) {
        var found = new HashMap<String, String>();

        all(element).forEach(property -> found.put(property.getTagName(), text(property)));

        return found;
    }

    private static Map<String, String> managed(Element project) {
        var found = new HashMap<String, String>();

        child(project, "dependencyManagement").flatMap(element -> child(element, "dependencies"))
             .map(element -> elements(element, "dependency"))
             .or(List.of())
             .forEach(element -> own(element, "version").onPresent(version -> found.put(coordinates(element),
                                                                                        version)));

        return found;
    }

    private static List<Pom.Dependency> dependencies(Element project) {
        return child(project, "dependencies").map(element -> elements(element, "dependency"))
                    .or(List.of())
                    .stream()
                    .map(element -> Pom.Dependency.dependency(own(element, "groupId").or(""),
                                                              own(element, "artifactId").or(""),
                                                              own(element, "version")))
                    .toList();
    }

    private static String coordinates(Element dependency) {
        return own(dependency, "groupId").or("") + ":" + own(dependency, "artifactId").or("");
    }

    private static Option<Element> child(Element parent, String name) {
        var found = elements(parent, name);

        return found.isEmpty()
               ? Option.none()
               : Option.some(found.getFirst());
    }

    private static List<Element> elements(Element parent, String name) {
        return all(parent).stream()
                  .filter(element -> element.getTagName()
                                            .equals(name))
                  .toList();
    }

    private static List<Element> all(Element parent) {
        var found = new ArrayList<Element>();

        for (var node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element element) {
                found.add(element);
            }
        }

        return found;
    }

    private static Option<String> own(Element parent, String name) {
        return child(parent, name).map(PomFile::text);
    }

    private static String text(Element element) {
        return element.getTextContent()
                      .strip();
    }

    record unused() implements PomFile {}
}
