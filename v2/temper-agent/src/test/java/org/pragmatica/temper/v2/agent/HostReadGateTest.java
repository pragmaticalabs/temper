package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// The grep gate of C-S2-HOSTREAD (M2 and H1) over the agent module's own sources: no file-existence probe in main code (a
/// probe answers `false` for "cannot see", which then reads as "absent"; `HostFiles` is the one three-way read), and no
/// `/proc` or `/sys` literal outside the `HostPath` table, in main or test code. Item 8 (L8) is decided here, not built: WP1
/// has no consumer of time, so it carries no clock seam (nothing speculative); a clock read in main code fails this gate
/// until the first work package that needs time adds the seam (a `HostClock`, the one place allowed to read the system clock).
class HostReadGateTest {
    private static final Pattern PROBE = Pattern.compile("\\bFiles\\s*\\.\\s*(exists|notExists|isReadable|isRegularFile|isDirectory|isSymbolicLink)\\b"
                                                         + "|\\bimport\\s+static\\s+java\\.nio\\.file\\.Files\\b"
                                                         + "|\\.(canRead|exists|isFile|isDirectory)\\s*\\(\\s*\\)");
    private static final Pattern HOST_LITERAL = Pattern.compile("\"/(proc|sys)[/\"]");
    private static final Pattern CLOCK = Pattern.compile("\\bSystem\\s*\\.\\s*(currentTimeMillis|nanoTime)\\b"
                                                         + "|\\b(Instant|LocalDateTime|LocalDate|LocalTime|ZonedDateTime|OffsetDateTime|UtcInstant)\\s*\\.\\s*now\\b"
                                                         + "|\\bClock\\s*\\.\\s*(system|tick)\\w*\\b"
                                                         + "|\\bnew\\s+Date\\s*\\(\\s*\\)");
    private static final Path MAIN = Path.of("src/main/java");
    private static final Path TEST = Path.of("src/test/java");
    private static final List<String> CLOCK_HOMES = List.of("HostClock.java");
    private static final List<String> LITERAL_HOMES = List.of("HostPath.java", "HostReadGateTest.java", "HostPathTableTest.java");

    private static List<Path> sources(Path dir) throws IOException {
        try (Stream<Path> walk = Files.walk(dir)) {
            return walk.filter(path -> path.toString().endsWith(".java")).toList();
        }
    }

    private static List<String> hits(Pattern pattern, List<Path> files, List<String> exempt) throws IOException {
        var found = new ArrayList<String>();

        for (var file : files) {
            if (exempt.contains(file.getFileName().toString())) {
                continue;
            }
            var lines = Files.readAllLines(file);
            for (var i = 0; i < lines.size(); i++) {
                if (pattern.matcher(lines.get(i)).find()) {
                    found.add(file + ":" + (i + 1));
                }
            }
        }
        return found;
    }

    @Test
    void theGateSeesTheSourcesItGuards() throws IOException {
        assertThat(sources(MAIN)).hasSizeGreaterThanOrEqualTo(19);
        assertThat(sources(TEST)).hasSizeGreaterThanOrEqualTo(10);
    }

    @Test
    void theProbePatternMatchesAProbeAndNothingElse() {
        assertThat(PROBE.matcher("return Files.exists(file)").find()).isTrue();
        assertThat(PROBE.matcher("Files . notExists(file)").find()).isTrue();
        assertThat(PROBE.matcher("Files.isReadable(file)").find()).isTrue();
        assertThat(PROBE.matcher("file.toFile().canRead()").find()).isTrue();
        assertThat(PROBE.matcher("import static java.nio.file.Files.exists;").find()).isTrue();
        assertThat(PROBE.matcher("Files.readString(file)").find()).isFalse();
    }

    @Test
    void theLiteralPatternMatchesAHostPathAndNothingElse() {
        assertThat(HOST_LITERAL.matcher(".file(\"/proc/meminfo\", text)").find()).isTrue();
        assertThat(HOST_LITERAL.matcher("ROOT = \"/sys/fs/cgroup/\"").find()).isTrue();
        assertThat(HOST_LITERAL.matcher("\"/work\"").find()).isFalse();
    }

    @Test
    void theClockPatternMatchesAClockReadAndNothingElse() {
        assertThat(CLOCK.matcher("var at = System.currentTimeMillis();").find()).isTrue();
        assertThat(CLOCK.matcher("long t = System . nanoTime();").find()).isTrue();
        assertThat(CLOCK.matcher("return Instant.now();").find()).isTrue();
        assertThat(CLOCK.matcher("UtcInstant.now()").find()).isTrue();
        assertThat(CLOCK.matcher("Clock.systemUTC()").find()).isTrue();
        assertThat(CLOCK.matcher("new Date()").find()).isTrue();
        assertThat(CLOCK.matcher("Instant.parse(text)").find()).isFalse();
        assertThat(CLOCK.matcher("var nowhere = 1; known(now)").find()).isFalse();
    }

    @Test
    void noClockReadInAgentMainCodeOutsideTheClockSeam() throws IOException {
        assertThat(hits(CLOCK, sources(MAIN), CLOCK_HOMES)).isEmpty();
    }

    @Test
    void noFileExistenceProbeInAgentMainCode() throws IOException {
        assertThat(hits(PROBE, sources(MAIN), List.of())).isEmpty();
    }

    @Test
    void noHostPathLiteralOutsideTheTableInMainCode() throws IOException {
        assertThat(hits(HOST_LITERAL, sources(MAIN), LITERAL_HOMES)).isEmpty();
    }

    @Test
    void noHostPathLiteralOutsideTheTableInTestFixtures() throws IOException {
        assertThat(hits(HOST_LITERAL, sources(TEST), LITERAL_HOMES)).isEmpty();
    }
}
