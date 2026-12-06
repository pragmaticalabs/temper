package org.pragmatica.temper.v2.agent.manifest;

/// One test report the run left behind: the report file's name (`TEST-pkg.Outer$Inner.xml`), the `classname` its `<testcase>`
/// elements carry, and how many `<testcase>` elements it holds. A report with none reports nothing (G3).
public record ReportedClass(String reportFile, String className, int testcases) {
    public static ReportedClass reportedClass(String reportFile, String className, int testcases) {
        return new ReportedClass(reportFile, className, testcases);
    }
}
