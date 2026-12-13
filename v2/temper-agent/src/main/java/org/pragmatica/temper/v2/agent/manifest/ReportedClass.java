package org.pragmatica.temper.v2.agent.manifest;

/// One test report the run left behind: the report file's name (`TEST-pkg.Outer.xml`), which carries its [ReportIdentity],
/// and how many `<testcase>` elements it holds. A report with none reports nothing (G3). The `classname` of its cases is
/// not kept: it is the binary name or the display text by plugin version, never an identity.
public record ReportedClass(String reportFile, int testcases) {
    public static ReportedClass reportedClass(String reportFile, int testcases) {
        return new ReportedClass(reportFile, testcases);
    }
}
