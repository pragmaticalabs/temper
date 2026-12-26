package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.pragmatica.temper.v2.agent.adapter.DockerRoot;
import org.pragmatica.temper.v2.agent.adapter.TreeAdapters;
import org.pragmatica.temper.v2.agent.drift.Drift;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.assertj.core.api.Assertions.assertThat;

/// The host `seed-host` writes is a host the agent reads as clean (#315: the docker data root was changed in `seed-host` alone, both
/// sides' own tests stayed green, and the live host drifted). The files come from the REAL `ops/v2/provision/seed-host`; the fake host
/// answers with the values those files set, and the agent's whole drift read runs on it.
/// Not covered, because `seed-host` renders neither: the two `vm.*` settings and the group set of `temper` (they stay at the
/// fixture's clean values).
class SeededHostReadsCleanTest {
    private static final Path PROVISION = Path.of("..", "..", "ops", "v2", "provision");
    private static final Path RENDERER = Path.of("src", "test", "resources", "render-seed-host.py");
    private static final String SYSTEM = "/etc/systemd/system/";
    private static final String QUEUE = SYSTEM + "temper.slice";
    private static final String LOGIN = SYSTEM + "user.slice.d/90-temper.conf";
    private static final String STANDING = SYSTEM + "system.slice.d/90-temper.conf";
    private static final String MANAGER = SYSTEM + "user@<T>.service.d/90-temper.conf";
    private static final String DOCKER = "/etc/systemd/user/temper-docker.service";

    private static Map<String, String> rendered(Path dir) throws Exception {
        var root = Files.readString(PROVISION.resolve("docker-root")).strip();
        var argv = new ArrayList<>(List.of("python3", "-I", RENDERER.toString(), PROVISION.resolve("seed-host").toString(), root));

        List.of(DriftFixture.Q, DriftFixture.L, DriftFixture.S, DriftFixture.S / 2, DriftFixture.L / 2).forEach(n -> argv.add(Long.toString(n)));

        var out = dir.resolve("rendered");
        var process = new ProcessBuilder(argv).redirectErrorStream(true).redirectOutput(out.toFile()).start();

        assertThat(process.waitFor(60, TimeUnit.SECONDS)).as("<<seed-host rendered in time>>").isTrue();
        assertThat(process.exitValue()).as("<<seed-host renders: %s>>", Files.readString(out)).isZero();

        var files = new TreeMap<String, String>();

        for (var line : Files.readAllLines(out)) {
            var tab = line.indexOf('\t');

            files.put(line.substring(0, tab), new String(Base64.getDecoder().decode(line.substring(tab + 1)), StandardCharsets.UTF_8));
        }
        return files;
    }

    /// The one value of `Key=` in a rendered file.
    private static String value(Map<String, String> files, String path, String key) {
        assertThat(files).as("<<seed-host writes %s>>", path).containsKey(path);

        var values = files.get(path).lines().filter(line -> line.startsWith(key + "=")).map(line -> line.substring(key.length() + 1)).toList();

        assertThat(values).as("<<%s sets %s once>>", path, key).hasSize(1);
        return values.getFirst();
    }

    private static String dataRoot(String execStart) {
        var found = Pattern.compile(" --data-root (\\S+)").matcher(execStart);

        assertThat(found.find()).as("<<the docker unit names its data root: %s>>", execStart).isTrue();
        return found.group(1);
    }

    /// What the agent finds different on a host whose files are `files`.
    private static List<String> differences(Path dir, Map<String, String> files) {
        var fixture = DriftFixture.clean(dir);
        var execStart = value(files, DOCKER, "ExecStart");
        var rootless = execStart.startsWith("/usr/bin/dockerd-rootless.sh ");

        fixture.memoryMax("temper.slice", Long.parseLong(value(files, QUEUE, "MemoryMax")))
               .memoryMax("user.slice", Long.parseLong(value(files, LOGIN, "MemoryMax")))
               .memoryMax("system.slice", Long.parseLong(value(files, STANDING, "MemoryMax")));
        fixture.host.file(HostPath.PROC_CGROUP.of(DriftFixture.MANAGER_PID), "0::/" + value(files, MANAGER, "Slice") + "/user@1001.service\n");
        fixture.commands.on(DriftFixture.DOCKER_ADJ, 0, value(files, DOCKER, "OOMScoreAdjust") + "\n")
                        .on(DriftFixture.DOCKER_ROOT, 0, dataRoot(execStart) + "\n")
                        .on(DriftFixture.DOCKER_SECURITY, 0, rootless ? DriftFixture.ROOTLESS : "[\"name=seccomp,profile=builtin\"]\n");

        return Drift.read(fixture.host.files(), TreeAdapters.rootedTree(dir), fixture.commands, DriftFixture.terms(), DockerRoot.PATH).unwrap().differences();
    }

    @Test
    void theHostSeedHostWrites_hasNoDrift(@TempDir Path dir) throws Exception {
        assertThat(differences(dir, rendered(dir))).as("<<seed-host and the agent disagree on a host nobody touched>>").isEmpty();
    }

    /// Each value seed-host sets is really compared: the same host with one of them changed drifts.
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        /etc/systemd/user/temper-docker.service              | --data-root /var/lib/temper-docker | --data-root %h/.local/share/docker | DockerRootDir
        /etc/systemd/user/temper-docker.service              | /usr/bin/dockerd-rootless.sh       | /usr/bin/dockerd                   | SecurityOptions
        /etc/systemd/user/temper-docker.service              | OOMScoreAdjust=-950                | OOMScoreAdjust=-900                | OOMScoreAdjust
        /etc/systemd/system/user@<T>.service.d/90-temper.conf | Slice=temper.slice                 | Slice=user.slice                   | the user manager is in
        /etc/systemd/system/temper.slice                     | MemoryMax=4                        | MemoryMax=5                        | temper.slice memory.max
        /etc/systemd/system/user.slice.d/90-temper.conf      | MemoryMax=8                        | MemoryMax=7                        | user.slice memory.max
        /etc/systemd/system/system.slice.d/90-temper.conf    | MemoryMax=6                        | MemoryMax=7                        | system.slice memory.max""")
    void oneChangedValueOfTheRenderedHost_isDrift(String path, String from, String to, String named, @TempDir Path dir) throws Exception {
        var files = rendered(dir);

        assertThat(files.get(path)).as("<<%s holds %s>>", path, from).contains(from);
        files.put(path, files.get(path).replace(from, to));
        assertThat(differences(dir, files)).singleElement().asString().contains(named);
    }
}
