package org.pragmatica.temper.v2.agent.source;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// #379, ruling C-379: `job.sh --bootstrap M` runs ONE pre-step before the main run, `mvn -B install -DskipTests -pl M -am`, built by job.sh alone, with the SAME `-Dmaven.repo.local` and repo tail as the main run
/// (`MAVEN_ARGS`, `--maven-args`). Its log is `<out>/bootstrap.log`, apart from the runs'. A failing pre-step is exit 8 and the main run never starts. The selection and the effective-POM probe belong to the
/// main run, and the launch marker is written after the pre-step, so the reports the run counts are the main run's alone.
class JobBootstrapTest {
    private static final String MODULES = "jbct/jbct-maven-plugin,jbct/slice-processor";

    @TempDir
    Path root;

    private static String mavenArgsOf(String call) {
        return call.substring("MAVEN_ARGS=".length(), call.indexOf(" ARGS="));
    }

    @Test
    void bothInvocationsShareTheRepoLocalAndTheTailAndThePreStepIsFixed() throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();

        var done = fx.job("--bundle", fx.bundle.toString(), "--bootstrap", MODULES, "--", "-pl", "core", "-am", "-Djbct.skip=false", "jbct:check");

        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(fx.calls()).as("the pre-step, then the main run").hasSize(2);
        var pre = fx.calls().get(0);
        var main = fx.calls().get(1);

        assertThat(pre).contains(" ARGS=-B install -DskipTests -pl " + MODULES + " -am CWD=");
        assertThat(main).contains(" ARGS=-B -pl core -am -Djbct.skip=false jbct:check CWD=");
        assertThat(mavenArgsOf(pre)).as("the same repo.local and tail").isEqualTo(mavenArgsOf(main))
                                    .contains("-Dmaven.repo.local=" + fx.ws + "/.m2-local")
                                    .contains(fx.tail.toString());
        assertThat(fx.file("trace")).contains("bootstrap\nrun\n");
        assertThat(fx.file("bootstrap-exit")).isEqualTo("0\n");
        assertThat(Files.exists(fx.out.resolve("bootstrap.log"))).as("its own log").isTrue();
        assertThat(Files.exists(fx.out.resolve("runs/1/mvn.log"))).as("the main run's log").isTrue();
    }

    @Test
    void aFailingBootstrapIsExit8AndTheMainRunNeverStarts() throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();

        var done = fx.job(Map.of("STUB_FAIL_ON", "install"), "--bundle", fx.bundle.toString(), "--bootstrap", MODULES, "--", "-pl", "core", "-am", "verify");

        assertThat(done.exit()).as(done.output()).isEqualTo(8);
        assertThat(fx.calls()).as("only the pre-step ran").hasSize(1);
        assertThat(fx.calls().getFirst()).contains("install -DskipTests -pl " + MODULES + " -am");
        assertThat(fx.file("bootstrap-exit")).isEqualTo("1\n");
        assertThat(fx.file("bootstrap.log")).contains("stub mvn: failing on install");
        assertThat(Files.exists(fx.out.resolve("runs/1"))).as("no main run directory").isFalse();
        assertThat(fx.file("trace")).contains("bootstrap").doesNotContain("run").doesNotContain("status");
        assertThat(Files.exists(fx.out.resolve("marker"))).as("the marker exists, so the seal reads findings").isTrue();
    }

    @Test
    void theEffectivePomProbeAndTheSelectionAreTheMainRunsAlone() throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();

        var done = fx.job("--bundle", fx.bundle.toString(), "--bootstrap", "core", "--pom-arg", "-B", "--pom-arg", "help:effective-pom", "--pom-arg", "-Doutput=" + fx.ws + "/.home/.temper/e.xml", "--", "-pl", "app", "-am", "test", "-Dtest=FooTest");

        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(fx.calls()).hasSize(3);
        assertThat(fx.calls().get(0)).contains("install -DskipTests -pl core -am").doesNotContain("-Dtest").doesNotContain("-pl app");
        assertThat(fx.calls().get(1)).contains("MAVEN_ARGS=-Daether.connector.connectTimeout=10000 -Daether.connector.requestTimeout=60000 ARGS=-B help:effective-pom").doesNotContain("install");
        assertThat(fx.calls().get(2)).contains("-pl app -am test -Dtest=FooTest").doesNotContain("install");
    }

    @Test
    void theMarkerIsWrittenAfterTheBootstrapSoItsReportsAreNotTheRuns() throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();

        var done = fx.job(Map.of("STUB_REPORT_ON", "install"), "--bundle", fx.bundle.toString(), "--bootstrap", "core", "--", "-pl", "core", "-am", "verify");

        assertThat(done.exit()).as(done.output()).isZero();
        var report = fx.ws.resolve("target/surefire-reports/TEST-b.B.xml");
        var markerMillis = Long.parseLong(fx.file("marker").trim()) / 1_000_000;

        assertThat(Files.getLastModifiedTime(report).toMillis()).as("the pre-step's report is older than the marker").isLessThan(markerMillis);
    }

    @Test
    void aWithoutBootstrapRunIsUnchanged() throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();

        var done = fx.job("--bundle", fx.bundle.toString(), "--", "test");

        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(fx.calls()).hasSize(1);
        assertThat(fx.file("trace")).doesNotContain("bootstrap");
        assertThat(Files.exists(fx.out.resolve("bootstrap.log"))).isFalse();
    }

    @Test
    void aBadModuleListIsRefusedByJobShBeforeAnyRun() throws Exception {
        for (var bad : new String[]{"-pl", "a,-x", "a:b", "a=b", "/abs", "../x", "a b", "a,", "a,,b"}) {
            var fx = new JobFixture(root.resolve(Integer.toString(bad.hashCode())), Map.of()).bundled();

            var done = fx.job("--bundle", fx.bundle.toString(), "--bootstrap", bad, "--", "test");

            assertThat(done.exit()).as(bad + ": " + done.output()).isEqualTo(2);
            assertThat(done.output()).contains("--bootstrap");
            assertThat(fx.calls()).as(bad).isEmpty();
        }
    }
}
