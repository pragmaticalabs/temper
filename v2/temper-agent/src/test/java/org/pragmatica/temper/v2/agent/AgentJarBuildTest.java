package org.pragmatica.temper.v2.agent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.Attributes.Name;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// The unit's `ExecStart` target is built by this module (S2 WP7 fix round 1, item 5): the file the unit runs with `-jar` exists
/// in the build output under its own name, and is runnable (a `Main-Class`, its dependencies inside). Without it S3A step 6 would
/// start a unit that crash-loops every 5 s. Surefire runs this class in `integration-test`, after `package`; the `test` phase
/// has no jar yet.
class AgentJarBuildTest {
    private static final String MAIN = "org.pragmatica.temper.v2.agent.adapter.AgentMain";

    /// The path `-jar` names in the unit's `ExecStart`.
    static String execStartJar(List<String> unit) {
        var words = unit.stream()
                        .filter(line -> line.startsWith("ExecStart="))
                        .flatMap(line -> Arrays.stream(line.split("\\s+")))
                        .toList();

        return words.get(words.indexOf("-jar") + 1);
    }

    private static Path built() throws Exception {
        var unit = Files.readAllLines(Path.of("..", "..", "ops", "v2", "agent", "temper-agent.service"));

        return Path.of("target", Path.of(execStartJar(unit)).getFileName().toString());
    }

    @Test
    void execStartJar_isInTheBuildOutput() throws Exception {
        assertThat(built()).isRegularFile();
    }

    @Test
    void execStartJar_isRunnable_withItsDependenciesInside() throws Exception {
        try (var jar = new JarFile(built().toFile())) {
            assertThat(jar.getManifest().getMainAttributes().getValue(Name.MAIN_CLASS)).isEqualTo(MAIN);
            assertThat(jar.getEntry(MAIN.replace('.', '/') + ".class")).isNotNull();
            assertThat(jar.getEntry("org/pragmatica/lang/Result.class")).isNotNull();
            assertThat(jar.getEntry("org/pragmatica/json/JsonMapper.class")).isNotNull();
            assertThat(jar.getEntry("org/pragmatica/temper/v2/protocol/poll/PollBody.class")).isNotNull();
        }
    }

    /// C-RELEASE-R1 (b): the built jar carries the TIP it was built for (`-Dtemper.tip`, "dev" by default) and prints it as its version, so the
    /// release smoke can check the bytes it publishes against the gated SHA.
    @Test
    void execStartJar_answersTheBuildTipToVersion() throws Exception {
        var java = ProcessHandle.current().info().command().orElseThrow();
        var process = new ProcessBuilder(java, "-jar", built().toString(), "--version").redirectErrorStream(true).start();
        var out = new String(process.getInputStream().readAllBytes());

        assertThat(process.waitFor()).as(out).isZero();
        assertThat(out).isEqualTo(System.getProperty("temper.tip", "dev") + "\n");
    }

    @Test
    void execStartJar_isReadFromTheUnit_notAssumed() {
        assertThat(execStartJar(List.of("ExecStart=/usr/bin/java -Xmx${X} -jar %h/.temper/agent/a.jar"))).isEqualTo("%h/.temper/agent/a.jar");
    }

    /// #442: the same tip must give the same jar bytes, or a re-run after a failed verify is refused by agent-install ("bytes differ under the same tip").
    /// What makes two builds differ is the entry timestamps; `project.build.outputTimestamp` (v2/pom.xml, 2026-01-01T12:00:00Z) fixes them. Shade copies a
    /// dependency's entries with the time they have in the dependency's own jar (fixed in the repository, w441a-6 saw them from 2024 to 2026-10), so the entries
    /// THIS build writes are the ones to pin: the manifest, META-INF/maven/org.pragmatica.temper.v2/ and everything under org/pragmatica/temper/ (this module and the reactor modules it shades).
    /// A build without the property stamps those with the build time. (A second full build cannot run inside this module's own `integration-test`.)
    @Test
    void jar_entriesThisBuildWritesCarryTheFixedOutputTimestamp_soTheSameTipGivesTheSameBytes() throws Exception {
        try (var jar = new JarFile(built().toFile())) {
            var ours = jar.stream().filter(e -> e.getName().equals("META-INF/MANIFEST.MF") || e.getName().startsWith("org/pragmatica/temper/") || e.getName().startsWith("META-INF/maven/org.pragmatica.temper.v2/")).toList();

            assertThat(ours).as("the entries this build writes are in the jar").hasSizeGreaterThan(100);
            assertThat(ours.stream().map(JarEntry::getTimeLocal).map(t -> t.toLocalDate()).distinct().toList())
                    .as("every entry this build writes carries the one fixed timestamp").containsExactly(LocalDate.of(2026, 1, 1));
        }
    }

    /// #442 (C-442-1): the other source of byte drift is a resource filled at build time. No entry of the jar may be a git-info or build-info file, by name.
    @Test
    void jar_holdsNoBuildTimeOrGitInfoResource() throws Exception {
        try (var jar = new JarFile(built().toFile())) {
            var names = jar.stream().map(JarEntry::getName).filter(n -> !n.endsWith("/")).toList();

            assertThat(names).noneMatch(n -> n.matches("(?i).*(git\\.properties|git-?info|build-?info|build-?time|build-?number|buildtimestamp).*"));
        }
    }
}
