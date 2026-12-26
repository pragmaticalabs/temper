package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamReader;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.adapter.ReportCounter;
import org.pragmatica.temper.v2.agent.manifest.ReportIdentity;
import org.pragmatica.temper.v2.agent.mutate.OwnRun;
import org.pragmatica.temper.v2.agent.mutate.Reports;
import org.pragmatica.temper.v2.agent.mutate.TestId;
import org.pragmatica.temper.v2.protocol.check.Components;


/// What a build's own `TEST-*.xml` reports under the workspace (`target/surefire-reports`, `target/failsafe-reports`) say: the testcases
/// per class and the failing `<classname>#<name>` (a `<failure>` or `<error>` child). They are CLEARED before each launch and the launch
/// is refused while any remains, and deleted once read, so a build's reports are its own (MU3, D1294): a torn report fails the read of
/// the build that wrote it (a build whose evidence is unusable, `NOT-RUN`, no verdict) and is cleared before the next one. A report
/// elsewhere than `target/...-reports` (a tracked fixture) is neither read nor removed. Marked guess: the `target/` scope. Marked guesses: a compile error is not detected here (a build that did not compile has no
/// reports and reads `BUILD-FAIL`, which carries no verdict either), and S4's report scan replaces this adapter when it lands.
public record SurefireReports(Path workspace) implements Reports {
    private static final List<String> REPORT_DIRECTORIES = List.of("surefire-reports", "failsafe-reports");
    private static final Cause DOCTYPE = Causes.cause("A report with a DOCTYPE is not read");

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
        return reportFiles().flatMap(paths -> tallies(paths).flatMap(found -> consumed(paths).map(_ -> found)))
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
               && ReportIdentity.isReportFile(path.getFileName().toString());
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

    private static Result<List<Tally>> tallies(List<Path> paths) {
        return Result.allOf(paths.stream().map(SurefireReports::tally));
    }

    /// One report, read as a stream over the factory of the agent's own reader (no DTD, CDATA in chunks) and its one open
    /// (no link followed, long attribute values cut), so what is held does not grow with the report (#622). Names are read as
    /// written, not by namespace.
    private static Result<Tally> tally(Path path) {
        return ReportCounter.opened(path).flatMap(stream -> closing(stream, scanned(stream)));
    }

    private static Result<Tally> closing(InputStream stream, Result<Tally> scanned) {
        var closed = Result.lift(Causes::fromThrowable, stream::close);

        return scanned.flatMap(tally -> closed.map(_ -> tally));
    }

    private static Result<Tally> scanned(InputStream stream) {
        return Result.lift(Causes::fromThrowable,
                           () -> unaware().createXMLStreamReader(stream))
                     .flatMap(SurefireReports::drained);
    }

    private static XMLInputFactory unaware() {
        var factory = ReportCounter.factory();

        factory.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, false);

        return factory;
    }

    private static Result<Tally> drained(XMLStreamReader reader) {
        var tally = Tally.tally();
        var more = Result.success(true);

        while (more.fold(_ -> false, again -> again)) {
            more = step(reader, tally);
        }

        return more.map(_ -> tally);
    }

    private static Result<Boolean> step(XMLStreamReader reader, Tally tally) {
        return Result.lift(Causes::fromThrowable, reader::hasNext).flatMap(has -> has
                                                                                  ? event(reader, tally)
                                                                                  : Result.success(false));
    }

    private static Result<Boolean> event(XMLStreamReader reader, Tally tally) {
        return Result.lift(Causes::fromThrowable, reader::next).flatMap(kind -> applied(reader, tally, kind));
    }

    private static Result<Boolean> applied(XMLStreamReader reader, Tally tally, int kind) {
        return kind == XMLStreamConstants.DTD
               ? DOCTYPE.result()
               : Result.success(fed(tally, reader, kind)).map(_ -> true);
    }

    private static Tally fed(Tally tally, XMLStreamReader reader, int event) {
        return switch (event) {
            case XMLStreamConstants.START_ELEMENT -> tally.start(reader.getLocalName(),
                                                                 attribute(reader, "classname"),
                                                                 attribute(reader, "name"));
            case XMLStreamConstants.END_ELEMENT -> tally.end();
            default -> tally;
        };
    }

    /// The attribute of exactly this name (no prefix), empty when there is none.
    private static String attribute(XMLStreamReader reader, String name) {
        return IntStream.range(0,
                               reader.getAttributeCount())
                        .filter(at -> name.equals(reader.getAttributeLocalName(at)) && Option.option(reader.getAttributePrefix(at))
                                                                                             .or("")
                                                                                             .isEmpty())
                        .mapToObj(reader::getAttributeValue)
                        .findFirst()
                        .orElse("");
    }

    private static Result<Unit> consumed(List<Path> paths) {
        return Result.allOf(paths.stream()
                                 .map(path -> Result.lift(Causes::fromThrowable,
                                                          () -> Files.deleteIfExists(path)))).map(_ -> Unit.unit());
    }

    private static OwnRun run(int exitCode, List<Tally> found) {
        return OwnRun.ownRun(exitCode,
                             found.stream()
                                  .flatMap(tally -> tally.cases()
                                                         .entrySet()
                                                         .stream())
                                  .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, Integer::sum)),
                             found.stream().flatMap(tally -> tally.failed()
                                                                  .values()
                                                                  .stream()).toList(),
                             false);
    }

    /// An open element: a testcase has its number in start order and its id, any other element the number 0.
    private record Open(int number, String id) {
        static Open open(int number, String id) {
            return new Open(number, id);
        }
    }

    /// What one report has shown so far, updated in place: the testcases per class, the failing ids by start order, and the open
    /// elements. A passing testcase leaves only its count.
    private record Tally(Map<String, Integer> cases,
                         SortedMap<Integer, String> failed,
                         Deque<Open> open,
                         AtomicInteger seen) {
        static Tally tally() {
            return new Tally(new HashMap<>(),
                             new TreeMap<>(),
                             new ArrayDeque<>(),
                             new AtomicInteger(),
                             new AtomicBoolean());
        }

        /// A `failure` or `error` fails the testcase it is a DIRECT child of.
        Tally start(String element, String className, String name) {
            if (element.equals("failure") || element.equals("error")) {
                Option.option(open.peek())
                      .filter(parent -> parent.number() > 0)
                      .onPresent(parent -> failed.put(parent.number(),
                                                      parent.id()));
            }

            open.push(element.equals("testcase")
                      ? testcase(className, name)
                      : Open.open(0, ""));

            return this;
        }

        private Open testcase(String className, String name) {
            cases.merge(className, 1, Integer::sum);

            return Open.open(seen.incrementAndGet(),
                             TestId.testId(className, Option.some(name)).text());
        }

        Tally end() {
            open.pop();

            return this;
        }
    }
}
