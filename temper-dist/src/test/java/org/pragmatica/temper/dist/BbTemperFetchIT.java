package org.pragmatica.temper.dist;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/// #189: `bb-temper fetch` (and the per-module lines of `bb-temper report`) take every report directory the build wrote
/// under `<module>/target/`, not only `surefire-reports` and `failsafe-reports`: an execution with its own
/// `reportsDirectory` (temper-controller's `surefire-reports-one-carrier`) is a test-report directory too. The fetch FAILS
/// (exit 72, the directories named) when a fresh `TEST-*.xml` on the host is outside the fetched set, and takes only files
/// newer than `.bb/run.marker`: a directory whose files are all older is not a miss. Against an `ssh` stub that runs the
/// remote command locally, in a sandbox HOME.
class BbTemperFetchIT {
    private static final Instant NOW = Instant.now();
    private static final FileTime MARKER = FileTime.from(NOW.minusSeconds(600));
    private static final FileTime FRESH = FileTime.from(NOW.minusSeconds(60));
    private static final FileTime OLD = FileTime.from(NOW.minusSeconds(6000));

    @TempDir
    Path dir;

    private Path home;
    private Path co;
    private Path out;

    @BeforeEach
    void setUp() throws Exception {
        home = Files.createDirectories(dir.resolve("th"));
        TestHosts.write(home);
        var bin = Files.createDirectories(dir.resolve("bin"));

        MacScripts.executable(bin.resolve("ssh"), "exec bash -c \"${@: -1}\"\n");
        Files.createDirectories(home.resolve(".temper/bb-bind"));
        Files.writeString(home.resolve(".temper/bb-bind/fx-x"), "bigboy\n");
        Files.createDirectories(home.resolve("tools"));
        Files.copy(BbFixtures.OPS_BB.resolve("bb-queue-lib.sh"), home.resolve("tools/bb-queue-lib.sh"));
        co = Files.createDirectories(home.resolve("work/co/fx-x/.bb")).getParent();
        Files.writeString(co.resolve(".bb/build.log"), "BUILD SUCCESS\n");
        Files.setLastModifiedTime(Files.createFile(co.resolve(".bb/run.marker")), MARKER);
        out = dir.resolve("fetched");
    }

    private Path xml(String relDir, String name, FileTime mtime, int testcases) throws IOException {
        var d = Files.createDirectories(co.resolve(relDir));
        var f = d.resolve(name);

        Files.writeString(f, "<testsuite>" + "<testcase name=\"t\"/>".repeat(testcases) + "</testsuite>\n");
        Files.setLastModifiedTime(f, mtime);
        return f;
    }

    private MacScripts.Result temper(String verb, String... more) throws Exception {
        var env = MacScripts.env(Map.of("HOME",
                                        home.toString(),
                                        "PATH",
                                        dir.resolve("bin") + ":/usr/bin:/bin",
                                        "BB_OWNER",
                                        "fx"));
        var command = new ArrayList<>(List.of("bash", MacScripts.BB_TEMPER.toString(), verb, "fx-x"));

        command.addAll(List.of(more));
        return MacScripts.run(command, env, dir);
    }

    private MacScripts.Result fetch() throws Exception {
        return temper("fetch", out.toString());
    }

    private List<String> fetched() throws IOException {
        if (!Files.exists(out)) {
            return List.of();
        }
        try (Stream<Path> s = Files.walk(out)) {
            return s.filter(Files::isRegularFile).map(p -> out.relativize(p).toString()).sorted().toList();
        }
    }

    /// Arm (a), the issue's input: a module with an execution writing to `target/surefire-reports-<x>` -> its XML is in the fetch,
    /// beside the default directories. Mutation: the glob back to the two exact names -> the one-carrier file is missing
    /// (and, with the completeness check on, the fetch is refused: red either way).
    @Test
    void anExecutionsOwnReportsDirectory_isInTheFetch() throws Exception {
        xml("m/target/surefire-reports", "TEST-a.xml", FRESH, 1);
        xml("m/target/failsafe-reports", "TEST-b.xml", FRESH, 1);
        xml("m/target/surefire-reports-one-carrier", "TEST-c.xml", FRESH, 10);
        var run = fetch();

        assertThat(run.rc()).as(run.err()).isZero();
        assertThat(fetched()).containsExactly(".bb/build.log",
                                              "m/target/failsafe-reports/TEST-b.xml",
                                              "m/target/surefire-reports-one-carrier/TEST-c.xml",
                                              "m/target/surefire-reports/TEST-a.xml");
    }

    /// The bb-test launcher's own XML (`target/bb-test-reports/<ticket>/[run<i>/]`) is a build-written report directory too: it is
    /// fetched, not refused. Mutation: the name pattern narrowed to surefire/failsafe -> the fetch is refused (exit 72), red.
    @Test
    void theBbTestLaunchersReports_areInTheFetch() throws Exception {
        xml("m/target/bb-test-reports/1-1", "TEST-a.xml", FRESH, 1);
        xml("m/target/bb-test-reports/2-1/run2", "TEST-b.xml", FRESH, 1);
        var run = fetch();

        assertThat(run.rc()).as(run.err()).isZero();
        assertThat(fetched()).containsExactly(".bb/build.log",
                                              "m/target/bb-test-reports/1-1/TEST-a.xml",
                                              "m/target/bb-test-reports/2-1/run2/TEST-b.xml");
    }

    /// Arm (b): a fresh report directory outside the fetched set (a nested module's target, a directory no name pattern takes) fails
    /// the fetch with exit 72 naming it, and nothing is fetched. Mutation: the completeness check removed -> exit 0, red.
    @Test
    void aReportDirectoryTheFetchDoesNotTake_failsTheFetch_namingIt() throws Exception {
        xml("m/target/surefire-reports", "TEST-a.xml", FRESH, 1);
        xml("outer/inner/target/surefire-reports", "TEST-n.xml", FRESH, 1);
        xml("m/target/custom-xml", "TEST-x.xml", FRESH, 1);
        var run = fetch();

        assertThat(run.rc()).as(run.out()).isEqualTo(72);
        assertThat(run.err()).contains("./outer/inner/target/surefire-reports", "./m/target/custom-xml")
                             .doesNotContain("./m/target/surefire-reports\n");
        assertThat(fetched()).isEmpty();
    }

    /// A directory whose files are all older than the marker is not a miss and is not fetched (the run did not write it). Mutation:
    /// the marker filter dropped from the completeness check -> the stale directory fails the fetch, red; dropped from the fetch ->
    /// the stale file is fetched, red.
    @Test
    void aDirectoryOlderThanTheMarker_isNeitherAMiss_norFetched() throws Exception {
        xml("m/target/surefire-reports", "TEST-a.xml", FRESH, 1);
        xml("m/target/surefire-reports-old", "TEST-o.xml", OLD, 1);
        xml("outer/inner/target/surefire-reports", "TEST-n.xml", OLD, 1);
        xml("m/target/custom-xml", "TEST-x.xml", OLD, 1);
        var run = fetch();

        assertThat(run.rc()).as(run.err()).isZero();
        assertThat(fetched()).containsExactly(".bb/build.log", "m/target/surefire-reports/TEST-a.xml");
    }

    /// Fixture XML is no report directory: under a module's `src/`, copied into `target/classes` or `target/test-classes`, or inside
    /// the checkout's own `.m2-local` and `.git`, however fresh, it neither fails the fetch nor is fetched. Mutation: any of the
    /// prunes removed -> that file is a miss, exit 72, red.
    @Test
    void fixtureXml_andTheLocalMavenRepo_areNotMisses() throws Exception {
        xml("m/target/surefire-reports", "TEST-a.xml", FRESH, 1);
        xml("m/src/test/resources/fx", "TEST-f.xml", FRESH, 1);
        xml("m/target/test-classes/fx", "TEST-g.xml", FRESH, 1);
        xml("m/target/classes/fx", "TEST-h.xml", FRESH, 1);
        xml(".m2-local/x/target/surefire-reports", "TEST-z.xml", FRESH, 1);
        xml(".git/fx", "TEST-y.xml", FRESH, 1);
        var run = fetch();

        assertThat(run.rc()).as(run.err()).isZero();
        assertThat(fetched()).containsExactly(".bb/build.log", "m/target/surefire-reports/TEST-a.xml");
    }

    /// A fetch with no report at all is as before: build.log only, exit 0.
    @Test
    void aBuildWithNoReports_fetchesTheBuildLogOnly() throws Exception {
        var run = fetch();

        assertThat(run.rc()).as(run.err()).isZero();
        assertThat(fetched()).containsExactly(".bb/build.log");
    }

    /// The report arm counts the execution's own directory too, as its own line (label: the directory name without `-reports`);
    /// the default directories keep their legacy `surefire` / `failsafe` lines. Mutation: the report loop back to the two exact
    /// names -> no `surefire-one-carrier` line, red.
    @Test
    void report_countsAnExecutionsOwnReportsDirectory_asItsOwnLine() throws Exception {
        xml("m/target/surefire-reports", "TEST-a.xml", FRESH, 2);
        xml("m/target/failsafe-reports", "TEST-b.xml", FRESH, 3);
        xml("m/target/surefire-reports-one-carrier", "TEST-c.xml", FRESH, 10);
        xml("m/target/surefire-reports-old", "TEST-o.xml", OLD, 7);
        var run = temper("report");

        assertThat(run.rc()).as(run.err()).isZero();
        assertThat(run.out()).containsPattern("m surefire\\s+2 testcases, failures 0")
                             .containsPattern("m failsafe\\s+3 testcases, failures 0")
                             .containsPattern("m surefire-one-carrier\\s+10 testcases, failures 0")
                             .doesNotContain("surefire-old");
    }

    private void hostDefines(String globs) throws IOException {
        var lib = home.resolve("tools/bb-queue-lib.sh");

        Files.writeString(lib, Files.readString(lib).replaceAll("(?m)^BB_REPORT_DIRS=.*$", globs == null ? "" : "BB_REPORT_DIRS='" + globs + "'"));
    }

    /// The report directories are the HOST's definition (BB_REPORT_DIRS in its bb-queue-lib.sh), not a list in bb-temper: a host whose
    /// definition adds a directory has it fetched. Mutation: the glob list written into bb-temper again -> the extra directory is a miss
    /// (exit 72), red.
    @Test
    void theHostsDefinitionDrivesTheFetch() throws Exception {
        hostDefines("surefire-reports* failsafe-reports* bb-test-reports extra-xml");
        xml("m/target/extra-xml", "TEST-e.xml", FRESH, 1);
        var run = fetch();

        assertThat(run.rc()).as(run.err()).isZero();
        assertThat(fetched()).containsExactly(".bb/build.log", "m/target/extra-xml/TEST-e.xml");
    }

    /// A host whose lib carries no definition cannot say what the report directories are: the fetch is refused (exit 73) and nothing is
    /// fetched, never a narrower guess; `report` says its counts are unavailable instead of printing none. Mutation: an empty definition
    /// treated as "fetch nothing" -> exit 0, red.
    @Test
    void aHostWithoutTheDefinition_refusesTheFetch_andReportSaysCountsAreUnavailable() throws Exception {
        hostDefines(null);
        xml("m/target/surefire-reports", "TEST-a.xml", FRESH, 1);
        var fetch = fetch();
        var report = temper("report");

        assertThat(fetch.rc()).as(fetch.out()).isEqualTo(73);
        assertThat(fetch.err()).contains("defines no BB_REPORT_DIRS");
        assertThat(fetched()).isEmpty();
        assertThat(report.out()).contains("counts below are unavailable, not zero").doesNotContain("testcases");
    }

    /// The real full run (c-full, 17ee0825f) was REFUSED by the completeness check: temper-worker's docker IT copies a nested job workspace under
    /// `<module>/target/docker-it/evidence-*/` whose own `target/surefire-reports/TEST-*.xml` are fresh. They are the evidence of a build run INSIDE a
    /// test, not this build's reports, so they are neither fetched nor a miss. Mutation: the docker-it prune dropped -> exit 72 naming it, red.
    @Test
    void aNestedJobsEvidenceUnderDockerIt_isNeitherAMiss_norFetched() throws Exception {
        xml("m/target/surefire-reports", "TEST-a.xml", FRESH, 1);
        xml("m/target/docker-it/evidence-1/home/.temper/jobs/7/units/main/reports/core/target/surefire-reports", "TEST-n.xml", FRESH, 1);
        var run = fetch();

        assertThat(run.rc()).as(run.err()).isZero();
        assertThat(fetched()).containsExactly(".bb/build.log", "m/target/surefire-reports/TEST-a.xml");
    }

    /// The docker-it exemption is as narrow as its cause: only `<module>/target/docker-it/` directly under a reactor module's target. A real report
    /// directory nested under a path that merely contains `docker-it` elsewhere (a nested module's own target/docker-it, a module named docker-it)
    /// is still scanned, hence a miss when the fetch does not take it. Mutation: the exemption widened to `*/target/docker-it` at any depth (find's
    /// -path `*` spans slashes) -> the nested module's directory is not named, red.
    @Test
    void aReportDirectoryNestedUnderADockerItNameElsewhere_isStillScanned() throws Exception {
        xml("m/target/surefire-reports", "TEST-a.xml", FRESH, 1);
        xml("m/target/docker-it/evidence-1/target/surefire-reports", "TEST-e.xml", FRESH, 1);
        xml("outer/inner/target/docker-it/evidence-2/target/surefire-reports", "TEST-n.xml", FRESH, 1);
        xml("docker-it/target/failsafe-reports-x/deeper", "TEST-d.xml", FRESH, 1);
        var run = fetch();

        assertThat(run.rc()).as(run.out()).isEqualTo(72);
        assertThat(run.err()).contains("./outer/inner/target/docker-it/evidence-2/target/surefire-reports", "./docker-it/target/failsafe-reports-x/deeper")
                             .doesNotContain("evidence-1");
        assertThat(fetched()).isEmpty();
    }

    /// #189 F1: a host listing that cannot be read refuses the fetch; an unreadable directory is never a smaller (passing) listing. The input:
    /// a report directory the fetching user cannot enter. Mutation: find's errors discarded again (`2> /dev/null`) -> exit 0 with the
    /// readable files only, red.
    @Test
    void anUnreadableDirectoryOnTheHost_refusesTheFetch_nonzero() throws Exception {
        xml("m/target/surefire-reports", "TEST-a.xml", FRESH, 1);
        var hidden = xml("m/target/failsafe-reports-x", "TEST-h.xml", FRESH, 1).getParent();

        assertThat(hidden.toFile().setReadable(false) && hidden.toFile().setExecutable(false)).isTrue();
        try {
            assumeFalse(Files.isReadable(hidden), "root reads everything: the input cannot be built");
            var run = fetch();

            assertThat(run.rc()).as(run.out()).isEqualTo(74);
            assertThat(run.err()).contains("failsafe-reports-x");
            assertThat(fetched()).isEmpty();
        } finally {
            hidden.toFile().setReadable(true);
            hidden.toFile().setExecutable(true);
        }
    }

    /// #189 F1: the completeness scan lists the whole checkout, so a directory nobody's report glob names, which the fetched set never
    /// enters, is still a listing the fetch must be able to read: unreadable -> refused. Only the scan sees it (the fetched set's
    /// own errors cannot stand in), so this pins the scan's error check. Mutation: the scan's find errors discarded again -> exit 0, red.
    @Test
    void anUnreadableDirectoryOutsideEveryReportGlob_refusesTheFetch_nonzero() throws Exception {
        xml("m/target/surefire-reports", "TEST-a.xml", FRESH, 1);
        var hidden = Files.createDirectories(co.resolve("m/target/elsewhere"));

        assertThat(hidden.toFile().setReadable(false) && hidden.toFile().setExecutable(false)).isTrue();
        try {
            assumeFalse(Files.isReadable(hidden), "root reads everything: the input cannot be built");
            var run = fetch();

            assertThat(run.rc()).as(run.out()).isEqualTo(74);
            assertThat(run.err()).contains("elsewhere");
            assertThat(fetched()).isEmpty();
        } finally {
            hidden.toFile().setReadable(true);
            hidden.toFile().setExecutable(true);
        }
    }

    /// #189 F1: no .bb/run.marker means the run's reports cannot be told from older ones: the fetch is refused, never an empty listing.
    /// Mutation: the marker check removed -> find fails silently, nothing is listed, exit 0, red.
    @Test
    void aMissingRunMarker_refusesTheFetch_nonzero() throws Exception {
        xml("m/target/surefire-reports", "TEST-a.xml", FRESH, 1);
        Files.delete(co.resolve(".bb/run.marker"));
        var run = fetch();

        assertThat(run.rc()).as(run.out()).isEqualTo(74);
        assertThat(run.err()).contains("run.marker", "cannot be told from older ones");
        assertThat(fetched()).isEmpty();
    }

    /// #189 F1, report side: a report directory the user cannot enter is named as unavailable, never left out of the counts as if empty.
    /// Mutation: the discard back on the report's find -> no such line, red.
    @Test
    void report_namesAnUnreadableDirectory_asUnavailable_notAsZero() throws Exception {
        xml("m/target/surefire-reports", "TEST-a.xml", FRESH, 1);
        var hidden = xml("m/target/failsafe-reports-x", "TEST-h.xml", FRESH, 1).getParent();

        assertThat(hidden.toFile().setReadable(false) && hidden.toFile().setExecutable(false)).isTrue();
        try {
            assumeFalse(Files.isReadable(hidden), "root reads everything: the input cannot be built");
            var report = temper("report");

            assertThat(report.out()).contains("m surefire 1 testcases").containsPattern("m failsafe-x .*unreadable.*not zero");
        } finally {
            hidden.toFile().setReadable(true);
            hidden.toFile().setExecutable(true);
        }
    }
}
