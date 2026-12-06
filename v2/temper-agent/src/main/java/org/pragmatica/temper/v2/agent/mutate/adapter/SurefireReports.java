package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.xml.parsers.DocumentBuilderFactory;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.mutate.OwnRun;
import org.pragmatica.temper.v2.agent.mutate.Reports;
import org.pragmatica.temper.v2.protocol.check.Components;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;


/// What a build's own `TEST-*.xml` reports under the workspace (`target/surefire-reports`, `target/failsafe-reports`) say: the testcases
/// per class and the failing `<classname>#<name>` (a `<failure>` or `<error>` child). The files are DELETED once read, so the next
/// build's reports are its own (MU3, D1294). Marked guesses: a compile error is not detected here (a build that did not compile has no
/// reports and reads `BUILD-FAIL`, which carries no verdict either), and S4's report scan replaces this adapter when it lands.
public record SurefireReports(Path workspace) implements Reports {
    private static final String NO_DOCTYPE = "http://apache.org/xml/features/disallow-doctype-decl";

    public SurefireReports(Path workspace) {
        this.workspace = workspace;
        Components.nonNull(this);
    }

    public static SurefireReports surefireReports(Path workspace) {
        return new SurefireReports(workspace);
    }

    @Override
    public Result<OwnRun> collect(int exitCode) {
        return reportFiles().flatMap(paths -> cases(paths).flatMap(found -> consumed(paths, found)))
                          .map(found -> run(exitCode, found));
    }

    private Result<List<Path>> reportFiles() {
        return Result.lift(Causes::fromThrowable,
                           () -> Files.walk(workspace))
                     .map(SurefireReports::listed)
                     .map(SurefireReports::reports);
    }

    private static List<Path> listed(Stream<Path> walk) {
        try (walk) {
            return walk.toList();
        }
    }

    private static List<Path> reports(List<Path> all) {
        return all.stream()
                  .filter(SurefireReports::isReport)
                  .toList();
    }

    private static boolean isReport(Path path) {
        var parent = path.getParent();

        return parent != null
               && path.getFileName()
                      .toString()
                      .startsWith("TEST-")
               && path.getFileName()
                      .toString()
                      .endsWith(".xml")
               && Stream.of("surefire-reports", "failsafe-reports").anyMatch(name -> name.equals(parent.getFileName()
                                                                                                       .toString()));
    }

    private static Result<List<Case>> cases(List<Path> paths) {
        return Result.allOf(paths.stream().map(SurefireReports::testcases)).map(lists -> lists.stream()
                                                                                              .flatMap(List::stream)
                                                                                              .toList());
    }

    private static Result<List<Case>> testcases(Path path) {
        return Result.success(DocumentBuilderFactory.newInstance())
                     .flatMap(factory -> Result.lift(Causes::fromThrowable,
                                                     () -> factory.setFeature(NO_DOCTYPE, true))
                                               .map(_ -> factory))
                     .flatMap(factory -> Result.lift(Causes::fromThrowable,
                                                     () -> factory.newDocumentBuilder()
                                                                  .parse(path.toFile())))
                     .map(document -> casesOf(document.getElementsByTagName("testcase")));
    }

    private static List<Case> casesOf(NodeList elements) {
        return IntStream.range(0,
                               elements.getLength())
                        .mapToObj(at -> (Element) elements.item(at))
                        .map(SurefireReports::caseOf)
                        .toList();
    }

    private static Case caseOf(Element element) {
        var children = element.getChildNodes();
        var failed = IntStream.range(0,
                                     children.getLength())
                              .mapToObj(children::item)
                              .filter(node -> node.getNodeType() == Node.ELEMENT_NODE)
                              .map(Node::getNodeName)
                              .anyMatch(name -> name.equals("failure") || name.equals("error"));

        return Case.testCase(element.getAttribute("classname"), element.getAttribute("name"), failed);
    }

    private static Result<List<Case>> consumed(List<Path> paths, List<Case> found) {
        return Result.allOf(paths.stream()
                                 .map(path -> Result.lift(Causes::fromThrowable,
                                                          () -> Files.deleteIfExists(path)))).map(_ -> found);
    }

    private static OwnRun run(int exitCode, List<Case> found) {
        return OwnRun.ownRun(exitCode,
                             found.stream().collect(Collectors.toMap(Case::className, _ -> 1, Integer::sum)),
                             found.stream().filter(Case::failed).map(Case::id).toList(),
                             false);
    }

    private record Case(String className, String name, boolean failed) {
        static Case testCase(String className, String name, boolean failed) {
            return new Case(className, name, failed);
        }

        String id() {
            return className + "#" + name;
        }
    }
}
