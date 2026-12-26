package org.pragmatica.temper.v2.agent.adapter;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.manifest.ReportIdentity;
import org.pragmatica.temper.v2.agent.report.LaunchMarker;
import org.pragmatica.temper.v2.agent.report.ReportScan;
import org.pragmatica.temper.v2.agent.report.ReportUnreadable;
import org.pragmatica.temper.v2.agent.report.Tally;
import org.pragmatica.temper.v2.agent.seam.HostError.Malformed;
import org.pragmatica.temper.v2.agent.seam.HostError.Unreadable;

import static org.pragmatica.lang.Option.option;
import static org.pragmatica.lang.Result.success;


/// Counts the `<testcase>` elements of the reports under a tree (VR2), never the `tests=` attribute. It reads `TEST-*.xml` in
/// `<tree>/**/target/{surefire,failsafe}-reports` and nothing outside the tree it is given, so a report left in a parent
/// directory is never counted (VR2, TK3). Only the reports THIS run wrote are counted (C-V213-R1 item 1, v1's `ReportCollector`): a regular file
/// (no symlink, FIFO or device: such an entry is skipped, never opened) last modified after the run's [LaunchMarker], opened without following a link;
/// a report the repository committed is older than the marker. A report that cannot be read or is not well-formed fails the whole count: an
/// unreadable report is never zero testcases (the C-S2-HOSTREAD rule applied to reports). A DOCTYPE is refused, so no entity
/// is ever resolved.
public sealed interface ReportCounter {
    String SUREFIRE = "surefire-reports";
    String FAILSAFE = "failsafe-reports";
    String TARGET = "target";
    /// The JDK parser's property that splits a CDATA section into events (the JDK 25 parser refuses its older name `http://www.oracle.com/xml/jaxp/properties/cdataChunkSize`, run w492-2), and the size of one in characters (marked guess: 64 Ki, a few buffers of the scanner).
    String CDATA_CHUNK = "jdk.xml.cdataChunkSize";
    Integer CDATA_CHUNK_CHARS = 65_536;
    String GENERAL_ENTITY_LIMIT = "jdk.xml.maxGeneralEntitySizeLimit";
    String TOTAL_ENTITY_LIMIT = "jdk.xml.totalEntitySizeLimit";

    static Result<Tally> tally(Path root, LaunchMarker marker) {
        return reports(root, marker).flatMap(reports -> tallied(root, reports));
    }

    /// The same over several trees (a workspace and the reports earlier runs kept), the tallies added.
    static Result<Tally> tally(List<Path> roots, LaunchMarker marker) {
        return Result.allOf(roots.stream().map(root -> tally(root, marker)).toList()).map(ReportCounter::summed);
    }

    /// The report files of the run under the root, sorted by path. A directory that cannot be listed fails the walk.
    static Result<List<Path>> reports(Path root, LaunchMarker marker) {
        return Result.lift(thrown -> unreadable(root, thrown),
                           () -> drained(Files.find(root,
                                                    Integer.MAX_VALUE,
                                                    writtenAfter(marker, ReportCounter::isReportName))));
    }

    /// The dumps of the run under the root, sorted by path (#583): what surefire writes beside the reports when a test JVM crashes or is stopped, a JVM's own `hs_err` file, and heap dumps. Regular files only: a directory named like one is not a dump.
    static Result<List<Path>> dumps(Path root, LaunchMarker marker) {
        return Result.lift(thrown -> unreadable(root, thrown),
                           () -> drained(Files.find(root,
                                                    Integer.MAX_VALUE,
                                                    writtenAfter(marker, ReportCounter::isDumpName).and((_, attributes) -> attributes.isRegularFile()))));
    }

    private static boolean isDumpName(Path path) {
        var name = name(path);

        return isHeapDump(path) || name.startsWith("hs_err_pid") || (name.endsWith(".dump") || name.endsWith(".dumpstream")) && inReportsDirectory(option(path.getParent()));
    }

    static boolean isHeapDump(Path path) {
        return name(path).endsWith(".hprof");
    }

    /// What surefire's own channel to the test JVM logged: many small files, and rarely the cause.
    static boolean isDumpStream(Path path) {
        return name(path).endsWith(".dumpstream");
    }

    /// A file the run wrote: named like a report, and neither a link nor a special file (their attributes are those of the entry itself: a walk does not follow a link), modified after the marker.
    private static BiPredicate<Path, BasicFileAttributes> writtenAfter(LaunchMarker marker, Predicate<Path> named) {
        return (path, attributes) -> named.test(path)
                                     && !attributes.isSymbolicLink()
                                     && !attributes.isOther()
                                     && marker.precedes(attributes.lastModifiedTime().to(TimeUnit.NANOSECONDS));
    }

    private static Result<Tally> tallied(Path root, List<Path> reports) {
        return Result.allOf(reports.stream().map(report -> tallyOf(root, report)).toList()).map(ReportCounter::summed);
    }

    private static Tally summed(List<Tally> tallies) {
        return tallies.stream()
                      .reduce(Tally.none(),
                              Tally::plus);
    }

    private static List<Path> drained(Stream<Path> walk) {
        try (walk) {
            return walk.sorted()
                       .toList();
        }
    }

    private static boolean isReportName(Path path) {
        var name = name(path);

        return ReportIdentity.isReportFile(name) && inReportsDirectory(option(path.getParent()));
    }

    private static boolean inReportsDirectory(Option<Path> directory) {
        return directory.filter(ReportCounter::isPlugin)
                        .flatMap(plugin -> option(plugin.getParent()))
                        .filter(target -> TARGET.equals(name(target)))
                        .isPresent();
    }

    private static boolean isPlugin(Path directory) {
        return SUREFIRE.equals(name(directory)) || FAILSAFE.equals(name(directory));
    }

    private static String name(Path path) {
        return option(path.getFileName()).map(Path::toString)
                     .or("");
    }

    /// One report: opened, scanned, and closed whichever way the scan ended.
    private static Result<Tally> tallyOf(Path root, Path report) {
        return opened(report).flatMap(stream -> closing(stream, scanned(root, report, stream), report));
    }

    /// The module a report belongs to: the workspace path of the directory holding its `target` (`.` for the root project). A report kept under `runs/<i>/reports/<path>` is the workspace's `<path>`.
    private static String moduleOf(Path root, Path report) {
        var directory = option(report.getParent()).flatMap(plugin -> option(plugin.getParent()))
                              .flatMap(target -> option(target.getParent()))
                              .or(root);
        var relative = root.relativize(directory);
        var names = IntStream.range(0,
                                    relative.getNameCount())
                             .mapToObj(index -> relative.getName(index)
                                                        .toString())
                             .filter(name -> !name.isEmpty())
                             .toList();
        var kept = names.size() >= 2 && ReportFindings.RUNS.equals(name(root)) && "reports".equals(names.get(1))
                   ? names.subList(2, names.size())
                   : names;

        return kept.isEmpty()
               ? "."
               : String.join("/", kept);
    }

    /// The one open of a report file, through the host adapter: the report readers (the tally here, the reported classes) share it.
    static Result<InputStream> opened(Path report) {
        return HostAdapters.openedNoFollow(report, thrown -> failed(report, thrown)).map(BoundedAttributes::boundedAttributes);
    }

    private static Result<Tally> closing(InputStream stream, Result<Tally> scanned, Path report) {
        var closed = Result.lift(thrown -> failed(report, thrown), stream::close);

        return scanned.flatMap(tally -> closed.map(_ -> tally));
    }

    private static Result<Tally> scanned(Path root, Path report, InputStream stream) {
        return Result.lift(thrown -> failed(report, thrown),
                           () -> factory().createXMLStreamReader(stream))
                     .flatMap(reader -> drained(reader, root, report));
    }

    /// No DTD and no external entity: the parser has nothing to resolve, and `drained` refuses the DOCTYPE event itself.
    /// Memory bounded independently of the size of any text node (C-T492 invariant 1, #492): the JDK's own parser (`newDefaultFactory`, never one found on the class path) reports
    /// character data in chunks of its buffer, but a CDATA section whole at `next()` unless [#CDATA_CHUNK] is set (JDK 9+), and surefire writes a suite's `<system-out>` as one CDATA
    /// section: a 317 MB one ran the agent's 1 GiB heap out (cloudbb-14, 2026-12-19). With the property set every CDATA section arrives as events of at most [#CDATA_CHUNK_CHARS]
    /// characters, which `ReportScan.characters` cuts to its own bound. Pinned by `ReportCountWithinHeapTest` (a 200 MiB section under a 128 MiB heap).
    static XMLInputFactory factory() {
        var factory = XMLInputFactory.newDefaultFactory();

        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(CDATA_CHUNK, CDATA_CHUNK_CHARS);
        // JDK 24+ counts every `&lt;` or `&#10;` against these; with no DTD nothing expands, and memory is bounded without them.
        factory.setProperty(GENERAL_ENTITY_LIMIT, 0);
        factory.setProperty(TOTAL_ENTITY_LIMIT, 0);

        return factory;
    }

    private static Result<Tally> drained(XMLStreamReader reader, Path root, Path report) {
        var scan = ReportScan.reportScan();
        var more = success(true);

        while (more.fold(_ -> false, again -> again)) {
            more = step(reader, scan, report);
        }

        return more.map(_ -> scan.tally(SUREFIRE.equals(name(report.getParent())),
                                        moduleOf(root, report)));
    }

    private static Result<Boolean> step(XMLStreamReader reader, ReportScan scan, Path report) {
        return Result.lift(thrown -> failed(report, thrown), reader::hasNext).flatMap(has -> has
                                                                                             ? event(reader,
                                                                                                     scan,
                                                                                                     report)
                                                                                             : success(false));
    }

    private static Result<Boolean> event(XMLStreamReader reader, ReportScan scan, Path report) {
        return Result.lift(thrown -> failed(report, thrown), reader::next).flatMap(kind -> applied(reader,
                                                                                                   scan,
                                                                                                   report,
                                                                                                   kind));
    }

    private static Result<Boolean> applied(XMLStreamReader reader, ReportScan scan, Path report, int kind) {
        return kind == XMLStreamConstants.DTD
               ? ReportUnreadable.reportUnreadable(report.toString(),
                                                   Malformed.malformed("report " + report, "a DOCTYPE is not allowed"))
                                 .result()
               : success(fed(reader, scan, kind)).map(_ -> true);
    }

    private static ReportScan fed(XMLStreamReader reader, ReportScan scan, int kind) {
        return switch (kind) {
            case XMLStreamConstants.START_ELEMENT -> scan.start(reader.getLocalName(),
                                                                option(reader.getAttributeValue(null, "classname")),
                                                                attribute(reader, "name"),
                                                                attribute(reader, "message"));
            case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA -> scan.characters(reader.getText());
            case XMLStreamConstants.END_ELEMENT -> scan.end(reader.getLocalName());
            default -> scan;
        };
    }

    private static String attribute(XMLStreamReader reader, String key) {
        return option(reader.getAttributeValue(null, key)).or("");
    }

    static Cause failed(Path report, Throwable thrown) {
        return ReportUnreadable.reportUnreadable(report.toString(),
                                                 thrown instanceof XMLStreamException
                                                 ? Malformed.malformed("report " + report, message(thrown))
                                                 : unreadable(report, thrown));
    }

    private static Cause unreadable(Path path, Throwable thrown) {
        return Unreadable.unreadable(path.toString(),
                                     thrown.getClass().getSimpleName() + ": " + message(thrown));
    }

    private static String message(Throwable thrown) {
        return option(thrown.getMessage()).or("");
    }

    record unused() implements ReportCounter {}
}
