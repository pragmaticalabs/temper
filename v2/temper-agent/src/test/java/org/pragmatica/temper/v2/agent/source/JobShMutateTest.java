package org.pragmatica.temper.v2.agent.source;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.mutate.adapter.JobFile;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;

/// C-MUTATE-WIRE, the launch seam: the argument vector `UnitArgv` builds for a `mutate` spec, run through the real `job.sh` in a prepared workspace. A mutate
/// unit must not run `mvn` itself (the driver runs every build, from its own cgroup): job.sh writes the job file the driver reads (`JobFile`, the one reader)
/// and EXECS `temper-agent mutate <job.json>`, so the unit's exit is the driver's. The driver is a recorder (`TEMPER_MUTATE_CMD`), `mvn` the fixture's stub.
class JobShMutateTest {
    private static final TicketId ID = TicketId.fromWire("t10000000001");
    private static final long BUDGET = 8L<< 30;
    /// [guess] D = 512 MiB, the driver JVM's need; C10 measurement settles it.
    private static final long DRIVER_NEED = 512L<< 20;

    @TempDir
    Path root;

    private JobFixture fx;
    private Path out;
    private Path driver;

    private void prepared() throws Exception {
        fx = new JobFixture(root, Map.of(".temper/mutants.json", "{\"mutants\":[]}\n")).mirrored();
        out = root.resolve("o").resolve(ID.value());
        driver = root.resolve("driver.sh");
        JobFixture.write(driver, """
            #!/usr/bin/env bash
            { echo "ARGS=$*"; echo "MAVEN_ARGS=$MAVEN_ARGS"; echo "PWD=$(pwd)"; } > "$STUB_DRIVER"
            cp "$2" "$STUB_DRIVER.job"
            exit "${STUB_DRIVER_EXIT:-0}"
            """);
        driver.toFile().setExecutable(true);

        var prepared = fx.phase("prepare", fx.sha, Map.of(), "--ws", root.resolve("w").resolve(ID.value()).toString(), "--out", out.toString());

        assertThat(prepared.exit()).as(prepared.output()).isZero();
    }

    private Spec spec(String kind, List<String> mutants) {
        return Spec.parse(RawSpec.rawSpec("o/r", fx.sha, kind, List.of("verify", "-pl", "v2"), List.of(), List.of(), Option.some(8), 1, false, mutants, false, "host",
                                          Option.some(600)),
                          64L<< 30)
                   .unwrap();
    }

    /// What the unit runs after the job script: the tail of the `systemd-run` vector the agent builds for this spec.
    private List<String> unitTail(Spec spec) {
        return unitTail(spec, BUDGET);
    }

    private List<String> unitTail(Spec spec, long budget) {
        var layout = UnitArgv.Layout.layout(root.resolve("w").toString(), root.resolve("m").toString(), root.resolve("o").toString(), root.resolve("j").toString());
        var vector = UnitArgv.unitArgv("1001", JobFixture.JOB.toString()).unwrap().withLayout(layout).start(ID, budget, spec, Option.none()).unwrap();

        return vector.subList(vector.indexOf(JobFixture.JOB.toString()) + 1, vector.size());
    }

    private int launched(Spec spec, Map<String, String> env) throws Exception {
        return launched(spec, BUDGET, env);
    }

    private int launched(Spec spec, long budget, Map<String, String> env) throws Exception {
        var command = new ArrayList<>(List.of("bash", JobFixture.JOB.toString()));
        var proc = root.resolve("proc-cgroup");

        Files.writeString(proc, "0::/user.slice/user-1001.slice/user@1001.service/temper.slice/temper-job-" + ID.value() + ".service\n");
        command.addAll(unitTail(spec, budget));

        var builder = new ProcessBuilder(command).redirectErrorStream(true);

        builder.environment().put("PATH", fx.bin + ":" + System.getenv("PATH"));
        builder.environment().put("STUB_CALLS", fx.calls.toString());
        builder.environment().put("STUB_DRIVER", root.resolve("driver.seen").toString());
        builder.environment().put("REAL_GIT", "/usr/bin/git");
        builder.environment().put("TEMPER_MUTATE_CMD", driver + " mutate");
        builder.environment().put("TEMPER_PROC_CGROUP", proc.toString());
        builder.environment().put("TEMPER_CGROUP_ROOT", HostPath.CGROUP_ROOT.path());
        builder.environment().putAll(env);

        var process = builder.start();
        var text = new String(process.getInputStream().readAllBytes());
        var code = process.waitFor();

        Files.writeString(root.resolve("job.sh.output"), text);

        return code;
    }

    private String driverSaw() throws IOException {
        var seen = root.resolve("driver.seen");

        return Files.exists(seen) ? Files.readString(seen) : "";
    }

    private JobFile jobFile() throws IOException {
        assertThat(root.resolve("driver.seen.job")).as("the driver was handed a job file").exists();

        return ProtocolJson.mapper().readString(Files.readString(root.resolve("driver.seen.job")), JobFile.class).unwrap();
    }

    private String output() throws IOException {
        return Files.readString(root.resolve("job.sh.output"));
    }

    @Test
    void aMutateSpec_launchesTheDriverOnTheJobFile_andRunsNoMavenItself() throws Exception {
        prepared();

        var code = launched(spec("mutate", List.of("m1", "m2")), Map.of());

        assertThat(code).as(output()).isZero();
        assertThat(driverSaw()).as("the driver is exec'd with `mutate <job.json>`").contains("ARGS=mutate " + out + "/mutate-job.json");
        assertThat(fx.calls()).as("job.sh itself runs no mvn for a mutate").isEmpty();
    }

    /// C-T-MEMBOOK am2: the driver learns that the unit is booked below what the lane asked, so a mutant whose JVM ran out of heap there is not checked. The spec asks for 8 GiB.
    @Test
    void theJobFile_saysWhetherTheUnitIsBookedBelowAsked() throws Exception {
        prepared();
        launched(spec("mutate", List.of("m1")), BUDGET - 1, Map.of());

        assertThat(jobFile().underBooked()).isTrue();

        launched(spec("mutate", List.of("m1")), BUDGET, Map.of());

        assertThat(jobFile().underBooked()).as("booked at asked").isFalse();
    }

    @Test
    void theJobFile_isTheOneTheDriverReads_withEveryFieldFromTheUnit() throws Exception {
        prepared();
        launched(spec("mutate", List.of("m1", "m2")), Map.of());

        var job = jobFile();

        assertThat(job.workspace()).isEqualTo(root.resolve("w").resolve(ID.value()).toString());
        assertThat(job.rows()).isEqualTo(out + "/rows");
        assertThat(job.log()).isEqualTo(out + "/mutate.log");
        assertThat(job.mutants()).as("C-S6-DEFS: the fixed path in the source").isEqualTo(".temper/mutants.json");
        assertThat(job.budget()).as("the unit's budget b").isEqualTo(BUDGET);
        assertThat(job.driverNeed()).as("the driver's need D").isEqualTo(DRIVER_NEED);
        assertThat(job.pl()).isEmpty();
        assertThat(job.argv()).as("every build is `mvn -B` and the spec's Maven arguments").containsExactly("mvn", "-B", "verify", "-pl", "v2");
        assertThat(job.cgroup()).as("the unit's own cgroup, read from /proc/self/cgroup").isEqualTo(
        HostPath.CGROUP_ROOT.path() + "/user.slice/user-1001.slice/user@1001.service/temper.slice/temper-job-" + ID.value() + ".service");
    }

    @Test
    void theDriverRunsInTheWorkspaceWithTheForcedRepository() throws Exception {
        prepared();
        launched(spec("mutate", List.of("m1")), Map.of());

        assertThat(driverSaw()).contains("MAVEN_ARGS=-Dmaven.repo.local=" + root.resolve("w").resolve(ID.value()) + "/.m2-local");
        assertThat(driverSaw()).contains("PWD=" + root.resolve("w").resolve(ID.value()));
    }

    @Test
    void anArgumentWithAQuoteOrABackslash_reachesTheDriverUnchanged() throws Exception {
        prepared();

        var raw = RawSpec.rawSpec("o/r", fx.sha, "mutate", List.of("verify", "-Dx=a\"b\\c"), List.of(), List.of(), Option.some(8), 1, false, List.of("m1"), false, "host", Option.some(600));

        launched(Spec.parse(raw, 64L<< 30).unwrap(), Map.of());

        assertThat(jobFile().argv()).containsExactly("mvn", "-B", "verify", "-Dx=a\"b\\c");
    }

    @Test
    void theUnitsExit_isTheDriversExit() throws Exception {
        prepared();

        assertThat(launched(spec("mutate", List.of("m1")), Map.of("STUB_DRIVER_EXIT", "16"))).as(output()).isEqualTo(16);
    }

    @Test
    void aBuildSpec_stillRunsMaven_andNeverTheDriver() throws Exception {
        prepared();

        var code = launched(spec("build", List.of()), Map.of());

        assertThat(code).as(output()).isZero();
        assertThat(fx.calls()).as("the build's mvn ran").anyMatch(call -> call.contains("ARGS=-B verify -pl v2"));
        assertThat(driverSaw()).as("no driver for a build").isEmpty();
    }

    @Test
    void aMutateWithRepoLocalInTheSourceConfig_isRefusedBeforeTheDriver() throws Exception {
        prepared();
        JobFixture.write(root.resolve("w").resolve(ID.value()).resolve(".mvn/maven.config"), "-Dmaven.repo.local=/x\n");

        var code = launched(spec("mutate", List.of("m1")), Map.of());

        assertThat(code).as(output()).isEqualTo(3);
        assertThat(Files.readString(out.resolve("refused"))).contains("repo-local-in-config");
        assertThat(driverSaw()).as("the driver never started").isEmpty();
    }

    @Test
    void aMutateUnitWithNoCgroupPath_isUsage2_andNoDriverStarts() throws Exception {
        prepared();
        Files.writeString(root.resolve("empty-cgroup"), "");

        var code = launched(spec("mutate", List.of("m1")), Map.of("TEMPER_PROC_CGROUP", root.resolve("empty-cgroup").toString()));

        assertThat(code).as(output()).isEqualTo(2);
        assertThat(output()).contains("cgroup");
        assertThat(driverSaw()).isEmpty();
    }
}
