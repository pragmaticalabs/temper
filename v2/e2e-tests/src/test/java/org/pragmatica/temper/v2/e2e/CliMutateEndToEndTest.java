package org.pragmatica.temper.v2.e2e;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Optional;
import java.util.stream.Stream;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.ReportFindings;
import org.pragmatica.temper.v2.agent.mutate.adapter.JobFile;
import org.pragmatica.temper.v2.agent.unit.RecordBuilder;
import org.pragmatica.temper.v2.agent.unit.RecordFindings;
import org.pragmatica.temper.v2.agent.unit.SealFacts;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;
import org.pragmatica.temper.v2.agent.window.JobMemory;
import org.pragmatica.temper.v2.agent.window.Window;
import org.pragmatica.temper.v2.cli.SubmitRequest;
import org.pragmatica.temper.v2.cli.adapter.Main;
import org.pragmatica.temper.v2.cli.adapter.Wiring;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.FindingsAbsent;
import org.pragmatica.temper.v2.protocol.record.MutantOutcome;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.FailureKind;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;

import static org.assertj.core.api.Assertions.assertThat;

/// C-MUTATE-WIRE, the proof from the verb to the unit: `temper mutate` (`adapter.Main.run`, the production `ControllerClient` over loopback HTTP) submits into temperd's real
/// submit route over a real PostgreSQL; the spec the controller stored is what the agent's `UnitArgv` turns into the unit's vector, and the real `job.sh` runs that vector in a
/// workspace prepared from the same repository. The two launch tests end in a recorder driver and a recording `mvn`: a mutate must end in the DRIVER (`temper-agent mutate <job.json>`) and never in `mvn`; a mutate that ran as a build is what they are red on.
/// The two verdict tests run the REAL driver (`MutateProcess`; `ModelKernel` replaces only the cgroup and `oom_score_adj` edge) with real Maven on a fixture module, from `job.sh` to the sealed record.
class CliMutateEndToEndTest {
    private static final String REPO = "pragmaticalabs/temper";
    private static final String LANE = "lane-e2e";
    private static final String BROKEN_BASE = "\n    @Test\n    void brokenBeforeAnyMutant() {\n        fail(\"control\");\n    }\n";
    private static final String OUT_OF_HEAP = "\n    @Test\n    void runsOutOfHeapUnderM1() {\n        if (Calc.add(2, 3) != 5) {\n            System.out.println(\"java.lang.OutOfMemoryError: Java heap space\");\n        }\n    }\n";

    @TempDir
    Path directory;

    private LiveTemperd temperd;

    @BeforeEach
    void launch() throws Exception {
        temperd = LiveTemperd.launch(directory.resolve("terra"));
        temperd.insertHost("e2e-host", 64);
    }

    @AfterEach
    void close() throws Exception {
        temperd.close();
    }

    @Test
    void cliMutate_storesAMutateTicket_andItsUnitLaunchesTheDriverNotMaven() throws Exception {
        var work = repository();
        var spec = work.resolve(".temper/mutants.json");

        var answer = Main.run(List.of("mutate", "--src", work.toString(), "--spec", spec.toString(), "--base", "HEAD~1", "--repo", REPO, "--lane", LANE, "--mem", "8", "--deadline", "10", "--",
                                      "verify", "-pl", "v2", "-am"),
                              temperd.cliEnvironment(directory.resolve("cli-home"))::get);

        assertThat(answer.code()).as("the verb: " + answer.err()).isZero();

        var stored = temperd.onlyTicket();

        assertThat(stored.spec().kind()).as("the wire kind the controller stored").isEqualTo(JobKind.MUTATE);
        assertThat(stored.spec().mutantIds()).containsExactly("m1", "m2");
        assertThat(stored.spec().args()).containsExactly("verify", "-pl", "v2", "-am");

        assertThatTheUnitLaunchesTheDriver(work, stored);
    }

    @Test
    void aMutateSpecSubmittedOnTheWire_isStoredByTheController_andItsUnitLaunchesTheDriverNotMaven() throws Exception {
        var work = repository();
        var env = Wiring.environment(temperd.cliEnvironment(directory.resolve("cli-home"))::get).unwrap();
        var blob = env.wire().upload(new byte[]{1, 2, 3}).unwrap().strip();
        var raw = RawSpec.rawSpec(REPO, git(work, "rev-parse", "HEAD").strip(), "mutate", List.of("verify"), List.of(), List.of(), Option.some(8), 1, false, List.of("m1", "m2"), false,
                                  "host", Option.some(600));
        var body = env.codec().write(SubmitRequest.submitRequest(LANE, raw, blob, Option.none())).unwrap();

        env.wire().submit(body).unwrap();

        assertThatTheUnitLaunchesTheDriver(work, temperd.onlyTicket());
    }

    /// C-MUTATE-WIRE-2, the verdict half, with the REAL driver (C-V278-R1 item 1): `job.sh` execs `MutateProcess` (`temper-agent mutate`), which reads the definitions from the prepared workspace, builds the control and each mutant
    /// with real Maven on a fixture module, and seals one row per mutant. m1 breaks what `CalcTest` asserts (killed), m2 breaks what no test asserts (survives). The record's mutate block holds those verdicts.
    @Test
    void theRealDriver_killsM1_survivesM2_andTheirVerdictsAreTheRecordsMutateBlock() throws Exception {
        var work = fixture("");
        var stored = submitted(work);
        var ran = runUnit(work, stored, Option.none());

        assertThat(ran.code()).as("job.sh: " + ran.output()).isZero();

        var record = sealed(ran, stored, Exit.Exited.exited(ran.code()));

        assertThat(record.mutate().isPresent()).as("the record's mutate block of a mutate ticket").isTrue();
        assertThat(record.mutate().unwrap().rows()).as("the kills from the real driver's rows")
                                                   .containsExactlyInAnyOrderEntriesOf(Map.of("m1", MutantOutcome.RED, "m2", MutantOutcome.SURVIVED));
    }

    /// The control arm (G6): the fixture's own tests are red before any mutant is applied, so the real driver exits 16 without building one; the record holds the exit 16 and a block with zero kills, and its verdict is
    /// `FAILED(control-red)`.
    @Test
    void aRedControl_makesTheRealDriverExit16_andARecordWithAMutateBlockOfZeroKills() throws Exception {
        var work = fixture(BROKEN_BASE);
        var stored = submitted(work);
        var ran = runUnit(work, stored, Option.none());

        assertThat(ran.code()).as("job.sh: " + ran.output()).isEqualTo(16);

        var record = sealed(ran, stored, Exit.Exited.exited(ran.code()));

        assertThat(record.mutate().isPresent()).as("the record's mutate block of a control-red mutate ticket").isTrue();
        assertThat(record.mutate().unwrap().rows().values()).as("no kill, no row with a verdict").noneMatch(MutantOutcome::carriesVerdict);
        assertThat(VerdictRules.verdict(record).unwrap()).isEqualTo(Verdict.Failed.failed(FailureKind.CONTROL_RED));
    }

    /// C-T-MEMBOOK am2 (temper#577): the unit is booked at 4 GiB, below the 8 GiB asked, and m1's build is red with a JVM's OutOfMemoryError in its log: m1 is not checked, the run is INCOMPLETE (15) and the record's cause leads with
    /// `oom-jvm`, by which the controller runs the ticket once more at asked. From `UnitArgv`'s flag through `job.sh`, the job file and the driver to the sealed record.
    @Test
    void aMutantOutOfHeapBelowAsked_isNotChecked_andTheRecordNamesOomJvm() throws Exception {
        var work = fixture(OUT_OF_HEAP);
        var stored = submitted(work);
        var ran = runUnit(work, bookedAt(stored, 4L << 30), Option.none());

        assertThat(ran.code()).as("job.sh: " + ran.output()).isEqualTo(15);

        var record = sealed(ran, stored, Exit.Exited.exited(ran.code()));

        assertThat(record.mutate().unwrap().rows()).containsExactlyInAnyOrderEntriesOf(Map.of("m1", MutantOutcome.OOM, "m2", MutantOutcome.SURVIVED));
        assertThat(record.cause().or("")).startsWith("oom-jvm").endsWith("mutants: m1");
    }

    /// The other arm: at the asked memory the same mutant counts as killed, because the control passed at that same memory.
    @Test
    void theSameMutantAtAskedIsKilled() throws Exception {
        var work = fixture(OUT_OF_HEAP);
        var stored = submitted(work);
        var ran = runUnit(work, stored, Option.none());

        assertThat(ran.code()).as("job.sh: " + ran.output()).isZero();
        assertThat(sealed(ran, stored, Exit.Exited.exited(ran.code())).mutate().unwrap().rows())
                .containsExactlyInAnyOrderEntriesOf(Map.of("m1", MutantOutcome.RED, "m2", MutantOutcome.SURVIVED));
    }

    private static LiveTemperd.Stored bookedAt(LiveTemperd.Stored stored, long budget) {
        return new LiveTemperd.Stored(stored.id(), stored.spec(), budget, stored.source());
    }

    private LiveTemperd.Stored submitted(Path work) throws Exception {
        var spec = work.resolve(".temper/mutants.json");
        var answer = Main.run(List.of("mutate", "--src", work.toString(), "--spec", spec.toString(), "--base", "HEAD~1", "--repo", REPO, "--lane", LANE, "--mem", "8", "--deadline", "10", "--",
                                      "-o", "test"),
                              temperd.cliEnvironment(directory.resolve("cli-home"))::get);

        assertThat(answer.code()).as("the verb: " + answer.err()).isZero();

        return temperd.onlyTicket();
    }

    /// The seal as the agent does it: the findings from the production `ReportFindings` (a failed read is `unreadable`, the seal's own degrade, `Sealer.expected`), the cause from the same source (`Sealer.assembled`), the record from `RecordBuilder`.
    private TicketRecord sealed(Ran ran, LiveTemperd.Stored stored, Exit exit) {
        var source = ReportFindings.reportFindings(ran.workspaces(), directory.resolve("out"), _ -> {});
        var found = source.findings(ran.id(), Option.some(stored.spec()))
                          .fold(cause -> RecordFindings.absent(FindingsAbsent.unreadable(cause.message())), findings -> findings);
        var window = Window.window(WindowKills.NONE, new WindowDeltas(0, List.of(), 0, 0, 0, 0, 0, false, false));
        var at = UtcInstant.fromWire("2026-12-07T08:00:00Z");

        return RecordBuilder.recordBuilder(ran.id(), "e2e-host", 1, "agent", at, Option.some(stored.spec()), false)
                            .record(SealFacts.sealFacts(exit, Option.some(at), Option.some(at), window, JobMemory.absent()), found, Option.none(), source.cause(ran.id(), Option.some(stored.spec()), exit))
                            .unwrap();
    }

    private void assertThatTheUnitLaunchesTheDriver(Path work, LiveTemperd.Stored stored) throws Exception {
        var ran = runUnit(work, stored, Option.some("echo \"ARGS=$*\" > \"$STUB_DRIVER\"\ncp \"$2\" \"$STUB_DRIVER.job\"\n"));
        var id = ran.id();
        var workspace = ran.workspaces().resolve(id.value());
        var out = ran.out();

        assertThat(ran.code()).as("job.sh: " + ran.output()).isZero();
        assertThat(Files.exists(directory.resolve("mvn.calls")) ? Files.readString(directory.resolve("mvn.calls")) : "")
                .as("a mutate ticket ran mvn in job.sh, as a build, instead of handing over to the driver").isEmpty();
        assertThat(directory.resolve("driver.seen")).as("the driver was never started").exists();
        assertThat(Files.readString(directory.resolve("driver.seen"))).contains("ARGS=mutate " + out + "/mutate-job.json");

        var job = ProtocolJson.mapper().readString(Files.readString(directory.resolve("driver.seen.job")), JobFile.class).unwrap();

        assertThat(job.workspace()).isEqualTo(workspace.toString());
        assertThat(job.mutants()).isEqualTo(".temper/mutants.json");
        assertThat(job.budget()).isEqualTo(stored.budget());
    }

    /// What one run of the unit's `job.sh` left: its exit, its output, the ticket's id, and the agent's directories (`<ws>/<id>` the workspace, `<out>/<id>` the out directory).
    private record Ran(int code, String output, TicketId id, Path workspaces, Path out) {}

    /// The unit as the agent starts it: `UnitArgv`'s vector for the stored spec, run by the real `job.sh`, whose driver (`TEMPER_MUTATE_CMD`) is a recorder running `driverBody`.
    private Ran runUnit(Path work, LiveTemperd.Stored stored, Option<String> recorder) throws Exception {
        var id = TicketId.fromWire(stored.id());
        var mirror = directory.resolve("mirrors").resolve(REPO + ".git");
        var workspace = directory.resolve("ws").resolve(id.value());
        var out = directory.resolve("out").resolve(id.value());
        var bin = Files.createDirectories(directory.resolve("bin"));
        var driver = directory.resolve("driver.sh");
        var script = Path.of("../temper-agent/src/main/sh/job.sh").toAbsolutePath().normalize();

        Files.createDirectories(mirror.getParent());
        git(directory, "clone", "-q", "--mirror", work.toString(), mirror.toString());
        git(mirror, "worktree", "add", "--detach", workspace.toString(), stored.spec().sha());
        recorder.onPresent(body -> install(bin, driver, body));
        if (recorder.isEmpty()) {
            // The unit's Maven runs with `-Dmaven.repo.local=<ws>/.m2-local` and a seed tail the host does not have (MavenArgs, forced by the unit): the fixture reads this build's own repository through the workspace's one.
            Files.createSymbolicLink(workspace.resolve(".m2-local"), Path.of(localRepository()));
        }
        Files.writeString(directory.resolve("proc-cgroup"), "0::/user.slice/temper-job-" + id.value() + ".service\n");

        var layout = UnitArgv.Layout.layout(directory.resolve("ws").toString(), directory.resolve("mirrors").toString(), directory.resolve("out").toString(), directory.resolve("jobs").toString());
        var vector = UnitArgv.unitArgv("1001", script.toString()).unwrap().withLayout(layout).start(id, stored.budget(), stored.spec(), Option.some(stored.source())).unwrap();
        var command = new ArrayList<>(List.of("bash", script.toString()));

        command.addAll(vector.subList(vector.indexOf(script.toString()) + 1, vector.size()));

        var builder = new ProcessBuilder(command).redirectErrorStream(true);

        builder.environment().put("STUB_CALLS", directory.resolve("mvn.calls").toString());
        builder.environment().put("STUB_DRIVER", directory.resolve("driver.seen").toString());
        builder.environment().put("PATH", recorder.isPresent() ? bin + ":" + System.getenv("PATH") : mavenBin() + ":" + System.getenv("PATH"));
        builder.environment().put("TEMPER_MUTATE_CMD", recorder.isPresent() ? driver + " mutate" : realDriver());
        builder.environment().put("TEMPER_PROC_CGROUP", directory.resolve("proc-cgroup").toString());

        var process = builder.start();
        var output = new String(process.getInputStream().readAllBytes());
        var code = process.waitFor();
        var log = out.resolve("mutate.log");

        output = output + (Files.exists(log) ? "\n--- the driver's build log:\n" + tail(Files.readString(log)) : "");

        return new Ran(code, output, id, directory.resolve("ws"), out);
    }

    /// The launch tests' stand-ins, a `mvn` that only records and a driver that records what it was handed: what is under test there is `job.sh`'s hand-over, not a build.
    private void install(Path bin, Path driver, String driverBody) {
        try {
            Files.writeString(bin.resolve("mvn"), "#!/usr/bin/env bash\necho \"ARGS=$*\" >> \"$STUB_CALLS\"\nexit 0\n");
            bin.resolve("mvn").toFile().setExecutable(true);
            Files.writeString(driver, "#!/usr/bin/env bash\n" + driverBody);
            driver.toFile().setExecutable(true);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /// The production driver as `job.sh` execs it, over the model kernel (`RealMutateDriver`): this JVM's own classpath carries the agent classes.
    private static String realDriver() {
        return Path.of(System.getProperty("java.home"), "bin", "java") + " -cp " + System.getProperty("java.class.path") + " " + RealMutateDriver.class.getName();
    }

    /// The Maven JVM that runs this test is one of this JVM's ancestors; its command line carries `-Dmaven.home=` and the repository options, and its working directory is where a relative repository path means.
    private static List<ProcessHandle> ancestors() {
        return Stream.iterate(ProcessHandle.current().parent(), Optional::isPresent, handle -> handle.flatMap(ProcessHandle::parent)).map(Optional::get).toList();
    }

    private static Optional<String> ancestorOption(String prefix) {
        return ancestors().stream()
                          .flatMap(handle -> handle.info().arguments().stream().flatMap(Arrays::stream))
                          .filter(argument -> argument.startsWith(prefix))
                          .map(argument -> argument.substring(prefix.length()))
                          .findFirst();
    }

    private static String mavenBin() {
        return ancestorOption("-Dmaven.home=").orElseGet(() -> System.getProperty("maven.home", "/usr/share/maven")) + "/bin";
    }

    /// The Maven repository this build resolved from (a relative `-Dmaven.repo.local` is the Maven JVM's working directory's): the fixture builds offline against it.
    private static String localRepository() {
        var option = ancestorOption("-Dmaven.repo.local=");

        return option.map(path -> Path.of(path).isAbsolute() ? path : workingDirectoryOfMaven().resolve(path).toString()).orElseGet(CliMutateEndToEndTest::derivedRepository);
    }

    private static Path workingDirectoryOfMaven() {
        return ancestors().stream()
                          .filter(handle -> handle.info().arguments().stream().flatMap(Arrays::stream).anyMatch(argument -> argument.startsWith("-Dmaven.home=")))
                          .map(handle -> Path.of("/proc/" + handle.pid() + "/cwd"))
                          .map(link -> {
                              try {
                                  return Files.readSymbolicLink(link);
                              } catch (java.io.IOException e) {
                                  throw new java.io.UncheckedIOException(e);
                              }
                          })
                          .findFirst()
                          .orElseThrow();
    }

    private static String derivedRepository() {
        var marker = "/org/junit/jupiter/";

        for (var entry : System.getProperty("java.class.path").split(java.io.File.pathSeparator)) {
            var at = entry.indexOf(marker);
            if (at > 0) {
                return entry.substring(0, at);
            }
        }

        throw new IllegalStateException("no Maven repository on the test classpath");
    }

    /// A one-module Maven fixture, committed as base then as head with the definitions: `Calc.add` is asserted by `CalcTest`, `Calc.isPositive` only at 5 and -5. m1 turns `a + b` into `a - b` (the test fails: killed); m2 turns `n > 0`
    /// into `n >= 0` (no test sees 0: it survives). `moreTests` is the text of more tests: `BROKEN_BASE` fails before any mutant, the control arm's red; `OUT_OF_HEAP` prints a JVM's OutOfMemoryError under m1 only.
    private Path fixture(String moreTests) throws Exception {
        var work = Files.createDirectories(directory.resolve("work"));

        git(work, "init", "-q", "-b", "main");
        Files.createDirectories(work.resolve("src/main/java"));
        Files.createDirectories(work.resolve("src/test/java"));
        Files.writeString(work.resolve("pom.xml"), POM);
        Files.writeString(work.resolve("src/main/java/Calc.java"),
                          "public final class Calc {\n    static int add(int a, int b) {\n        return a + b;\n    }\n\n    static boolean isPositive(int n) {\n        return n > 0;\n    }\n}\n");
        Files.writeString(work.resolve("src/test/java/CalcTest.java"),
                          "import org.junit.jupiter.api.Test;\nimport static org.junit.jupiter.api.Assertions.*;\n\nclass CalcTest {\n    @Test\n    void adds() {\n        assertEquals(5, Calc.add(2, 3));\n    }\n\n"
                          + "    @Test\n    void signs() {\n        assertTrue(Calc.isPositive(5));\n        assertFalse(Calc.isPositive(-5));\n    }\n"
                          + moreTests + "}\n");
        git(work, "add", "-A");
        commit(work, "base");
        // #387: the base must be reachable from a remote-tracking ref, as it is in a real clone
        git(work, "remote", "add", "origin", "https://github.com/" + REPO + ".git");
        git(work, "update-ref", "refs/remotes/origin/main", "HEAD");
        Files.createDirectories(work.resolve(".temper"));
        Files.writeString(work.resolve(".temper/mutants.json"),
                          "{\"mutants\":[{\"id\":\"m1\",\"file\":\"src/main/java/Calc.java\",\"old_text\":\"a + b\",\"new_text\":\"a - b\",\"expect\":[\"CalcTest\"]},"
                          + "{\"id\":\"m2\",\"file\":\"src/main/java/Calc.java\",\"old_text\":\"n > 0\",\"new_text\":\"n >= 0\",\"expect\":[\"CalcTest\"]}]}\n");
        git(work, "add", "-A");
        commit(work, "definitions");

        return work;
    }

    private static final String POM = """
            <project xmlns="http://maven.apache.org/POM/4.0.0">
              <modelVersion>4.0.0</modelVersion>
              <groupId>fixture</groupId>
              <artifactId>calc</artifactId>
              <version>1</version>
              <properties>
                <maven.compiler.release>25</maven.compiler.release>
                <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
              </properties>
              <dependencies>
                <dependency>
                  <groupId>org.junit.jupiter</groupId>
                  <artifactId>junit-jupiter</artifactId>
                  <version>5.13.4</version>
                  <scope>test</scope>
                </dependency>
              </dependencies>
              <build>
                <plugins>
                  <plugin><artifactId>maven-resources-plugin</artifactId><version>3.3.1</version></plugin>
                  <plugin><artifactId>maven-compiler-plugin</artifactId><version>3.15.0</version></plugin>
                  <plugin><artifactId>maven-surefire-plugin</artifactId><version>3.5.4</version></plugin>
                </plugins>
              </build>
            </project>
            """;

    private static String tail(String text) {
        return text.length() > 6000 ? text.substring(text.length() - 6000) : text;
    }

    /// Two commits: the base, and the head that adds the definitions file at the fixed path.
    private Path repository() throws Exception {
        var work = Files.createDirectories(directory.resolve("work"));

        git(work, "init", "-q", "-b", "main");
        Files.writeString(work.resolve("a.txt"), "one\n");
        git(work, "add", "-A");
        commit(work, "base");
        // #387: the base must be reachable from a remote-tracking ref, as it is in a real clone
        git(work, "remote", "add", "origin", "https://github.com/" + REPO + ".git");
        git(work, "update-ref", "refs/remotes/origin/main", "HEAD");
        Files.createDirectories(work.resolve(".temper"));
        Files.writeString(work.resolve(".temper/mutants.json"),
                          "{\"mutants\":[{\"id\":\"m1\",\"file\":\"a.txt\",\"old_text\":\"one\",\"new_text\":\"two\",\"expect\":[\"RedTest\"]},"
                          + "{\"id\":\"m2\",\"file\":\"a.txt\",\"old_text\":\"one\",\"new_text\":\"three\",\"expect\":[\"RedTest\"]}]}\n");
        git(work, "add", "-A");
        commit(work, "definitions");

        return work;
    }

    private static void commit(Path work, String message) throws Exception {
        git(work, "-c", "user.name=t", "-c", "user.email=t@example.invalid", "-c", "commit.gpgsign=false", "commit", "-q", "-m", message);
    }

    private static String git(Path in, String... args) throws Exception {
        var command = new ArrayList<String>(List.of("git", "-C", in.toString(),
                                                                // #288: no background git (maintenance, gc --auto) in a fixture repo
                                                                "-c", "gc.auto=0", "-c", "maintenance.auto=false", "-c", "gc.autoDetach=false"));

        command.addAll(List.of(args));

        var builder = new ProcessBuilder(command).redirectErrorStream(true);

        builder.environment().keySet().removeIf(name -> name.startsWith("GIT_"));

        var process = builder.start();
        var output = new String(process.getInputStream().readAllBytes());

        assertThat(process.waitFor()).as(String.join(" ", command) + ": " + output).isZero();

        return output;
    }
}
