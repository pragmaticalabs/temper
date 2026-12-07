package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.xml.parsers.DocumentBuilderFactory;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.mutate.OwnRun;
import org.pragmatica.temper.v2.agent.mutate.Reports;
import org.pragmatica.temper.v2.agent.mutate.TestId;
import org.pragmatica.temper.v2.protocol.check.Components;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;


/// What a build's own `TEST-*.xml` reports under the workspace (`target/surefire-reports`, `target/failsafe-reports`) say: the testcases
/// per class and the failing `<classname>#<name>` (a `<failure>` or `<error>` child). They are CLEARED before each launch and the launch
/// is refused while any remains, and deleted once read, so a build's reports are its own (MU3, D1294): a torn report fails the read of
/// the build that wrote it (a build whose evidence is unusable, `NOT-RUN`, no verdict) and is cleared before the next one. A report
/// elsewhere than `target/...-reports` (a tracked fixture) is neither read nor removed. Marked guess: the `target/` scope. Marked guesses: a compile error is not detected here (a build that did not compile has no
/// reports and reads `BUILD-FAIL`, which carries no verdict either), and S4's report scan replaces this adapter when it lands.
public record SurefireReports(Path workspace) implements Reports {
    private static final String NO_DOCTYPE = "http://apache.org/xml/features/disallow-doctype-decl";
    private static final List<String> REPORT_DIRECTORIES = List.of("surefire-reports", "failsafe-reports");

    private static final Fn1<Cause, String> LEFTOVER = Causes.forOneValue("A report from before the launch remains: %s");

    public SurefireReports(Path workspace) {
        this.workspace = workspace;
        Components.nonNull(this);
    }

    public static SurefireReports surefireReports(Path workspace) {
        return new SurefireReports(workspace);
    }

    /// Every report left is removed, and the launch is refused if any remains: a build reads only the reports it wrote itself.
    @Override
    public Result<Unit> clear() {
        return reportFiles().flatMap(SurefireReports::consumed)
                          .flatMap(_ -> reportFiles())
                          .flatMap(remaining -> Verify.ensure(remaining,
                                                              List::isEmpty,
                                                              left -> LEFTOVER.apply(left.getFirst().toString())))
                          .map(_ -> Unit.unit());
    }

    @Override
    public Result<OwnRun> collect(int exitCode) {
        return reportFiles().flatMap(paths -> cases(paths).flatMap(found -> consumed(paths).map(_ -> found)))
                          .map(found -> run(exitCode, found));
    }

    private Result<List<Path>> reportFiles() {
        return Result.lift(Causes::fromThrowable,
                           () -> Files.find(workspace, Integer.MAX_VALUE, SurefireReports::isReport))
                     .map(SurefireReports::listed);
    }

    private static List<Path> listed(Stream<Path> walk) {
        try (walk) {
            return walk.toList();
        }
    }

    /// A regular file `target/{surefire,failsafe}-reports/TEST-*.xml`: where a build writes its reports. A link is not followed (its
    /// attributes are its own), so it is neither read nor removed.
    private static boolean isReport(Path path, BasicFileAttributes attributes) {
        return attributes.isRegularFile()
               && reportDirectory(path)
               && path.getFileName()
                      .toString()
                      .startsWith("TEST-")
               && path.getFileName()
                      .toString()
                      .endsWith(".xml");
    }

    private static boolean reportDirectory(Path file) {
        return Option.option(file.getParent())
                     .filter(directory -> REPORT_DIRECTORIES.contains(nameOf(directory)))
                     .flatMap(directory -> Option.option(directory.getParent()))
                     .filter(parent -> "target".equals(nameOf(parent)))
                     .isPresent();
    }

    private static String nameOf(Path path) {
        return String.valueOf(path.getFileName());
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

    private static Result<Unit> consumed(List<Path> paths) {
        return Result.allOf(paths.stream()
                                 .map(path -> Result.lift(Causes::fromThrowable,
                                                          () -> Files.deleteIfExists(path)))).map(_ -> Unit.unit());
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
            return TestId.testId(className,
                                 Option.some(name))
                         .text();
        }
    }
}
