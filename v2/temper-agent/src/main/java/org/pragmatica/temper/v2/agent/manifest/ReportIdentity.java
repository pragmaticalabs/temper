package org.pragmatica.temper.v2.agent.manifest;

/// The manifest's unit of identity (CTO ruling 2026-12-13): the TOP-LEVEL test class, its fully qualified name, on both
/// sides. The expected side names a class by [#topLevel(String)] of its binary name; the reported side names a report by
/// the same function applied to its file's name (`TEST-<name>.xml`), the identity surefire and failsafe guarantee. A
/// `@Nested` class never forms its own identity, and neither does a `@DisplayName`: the `classname` attribute of a
/// `<testcase>` is the binary name or the display text by plugin version and is read nowhere here.
///
/// A `$` in a top-level class's own name is not modelled: the identity ends at the first one, on both sides alike.
public sealed interface ReportIdentity {
    String PREFIX = "TEST-";
    String SUFFIX = ".xml";

    /// The top-level class of a binary name (`p.Outer$Inner$Deep` is `p.Outer`); a name without `$` is its own.
    static String topLevel(String name) {
        var nested = name.indexOf('$');

        return nested <= 0
               ? name
               : name.substring(0, nested);
    }

    /// The identity of one report: its file `TEST-<name>.xml` read through [#topLevel(String)]; a file not so named
    /// keeps its own name, which no expectation claims, so it reads as drift.
    static String of(ReportedClass report) {
        var file = report.reportFile();

        return topLevel(file.startsWith(PREFIX) && file.endsWith(SUFFIX) && file.length() > PREFIX.length() + SUFFIX.length()
                        ? file.substring(PREFIX.length(),
                                         file.length() - SUFFIX.length())
                        : file);
    }

    record unused() implements ReportIdentity {}
}
